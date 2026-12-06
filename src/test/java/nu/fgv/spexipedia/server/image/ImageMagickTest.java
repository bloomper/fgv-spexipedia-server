/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nu.fgv.spexipedia.server.image;

import nu.fgv.spexipedia.server.config.SpexipediaProperties;
import nu.fgv.spexipedia.server.util.error.BadRequestException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Runs the ImageMagick on the path, as CI and the image have it. Without it the tests are skipped, except in CI
 * (.github/workflows/build.yml installs it), where they fail.
 */
class ImageMagickTest {

    @TempDir
    Path folder;

    @BeforeAll
    static void imageMagickIsInstalled() {
        final String path = System.getenv("PATH");
        final boolean installed = path != null && java.util.Arrays.stream(path.split(File.pathSeparator))
                .anyMatch(dir -> Files.isExecutable(Path.of(dir, "magick")) || Files.isExecutable(Path.of(dir, "convert")));

        if (!installed && System.getenv("CI") != null) {
            throw new AssertionError("ImageMagick is not installed, but CI must run the tests that need it");
        }
        assumeTrue(installed, "ImageMagick is not installed");
    }

    private ImageMagick magick() {
        final SpexipediaProperties properties = mock(SpexipediaProperties.class);

        when(properties.media()).thenReturn(new SpexipediaProperties.Media(folder, folder, "", DataSize.ofMegabytes(50), "auto"));
        return new ImageMagick(properties);
    }

    private Path image(final String format, final int width, final int height) throws IOException {
        final Path file = folder.resolve("upload-" + format);

        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), format, file.toFile());
        return file;
    }

    @Test
    void readsTheFormatFromTheFirstBytes() throws IOException {
        assertThat(ImageMagick.sniff(image("png", 4, 3))).isEqualTo(ImageMagick.Format.PNG);
        assertThat(ImageMagick.sniff(image("jpeg", 4, 3))).isEqualTo(ImageMagick.Format.JPEG);
        assertThat(ImageMagick.sniff(image("gif", 4, 3))).isEqualTo(ImageMagick.Format.GIF);

        final Path svg = Files.writeString(folder.resolve("picture.png"), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");
        final Path text = Files.writeString(folder.resolve("picture.svg"), "not <svg> at all");

        assertThat(ImageMagick.sniff(svg)).isEqualTo(ImageMagick.Format.SVG);
        assertThat(ImageMagick.sniff(text)).isNull();
    }

    private static final String DRAWING = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!-- a logo -->
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 200 100">
              <defs><linearGradient id="g"><stop offset="0" stop-color="#003"/><stop offset="1" stop-color="#36c"/></linearGradient></defs>
              <rect id="r" width="200" height="100" fill="url(#g)"/>
              <use xlink:href="#r" opacity="0.5"/>
              <text x="10" y="60" style="fill: white">FGV</text>
            </svg>
            """;

    @Test
    void acceptsAnSvgAndRendersItsVariants() throws IOException {
        final ImageMagick magick = magick();
        final Path source = Files.writeString(folder.resolve("logo"), DRAWING);
        final Path webp = folder.resolve("svg-thumbnail.webp");
        final Path jpeg = folder.resolve("svg-full.jpg");

        final ImageMagick.Info info = magick.identify(source);

        assertThat(info.contentType()).isEqualTo("image/svg+xml");
        assertThat(info.width()).isEqualTo(ImageSize.FULL.size());
        assertThat(info.height()).isEqualTo(ImageSize.FULL.size() / 2);

        magick.resize(source, 320, webp);
        magick.resize(source, ImageSize.FULL.size(), jpeg);

        assertThat(ImageMagick.sniff(webp)).isEqualTo(ImageMagick.Format.WEBP);
        assertThat(magick.identify(webp).width()).isEqualTo(320);
        assertThat(magick.identify(webp).height()).isEqualTo(160);
        assertThat(ImageMagick.sniff(jpeg)).isEqualTo(ImageMagick.Format.JPEG);
        assertThat(magick.identify(jpeg).width()).isEqualTo(ImageSize.FULL.size());
        // Drawn, not an empty canvas: the gradient's dark end on the left
        assertThat(ImageIO.read(jpeg.toFile()).getRGB(5, 5) & 0xFFFFFF).isNotEqualTo(0xFFFFFF);
        try (var files = Files.list(folder)) {
            assertThat(files.map(Path::toString)).noneMatch(name -> name.endsWith(".svg.png"));
        }
    }

    @Test
    void refusesAnSvgWithActiveContentOrExternalReferences() throws IOException {
        final ImageMagick magick = magick();
        final String[] unsafe = {
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>",
                "<svg xmlns:s=\"http://www.w3.org/2000/svg\"><s:script>alert(1)</s:script></svg>",
                "<svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"alert(1)\"/>",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><foreignObject><p>x</p></foreignObject></svg>",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><a href=\"javascript:alert(1)\"><rect/></a></svg>",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><image href=\"file:///etc/passwd\"/></svg>",
                "<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\"><image xlink:href=\"https://example.com/a.png\"/></svg>",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect fill=\"url(https://example.com/p.svg#g)\"/></svg>",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><style>@import 'https://example.com/a.css';</style></svg>",
                "<?xml version=\"1.0\"?><!DOCTYPE svg [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><svg xmlns=\"http://www.w3.org/2000/svg\"><text>&x;</text></svg>",
                "<!DOCTYPE svg PUBLIC \"-//W3C//DTD SVG 1.1//EN\" \"http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd\"><svg xmlns=\"http://www.w3.org/2000/svg\"/>",
        };

        for (int i = 0; i < unsafe.length; i++) {
            final Path file = Files.writeString(folder.resolve("unsafe-" + i), unsafe[i]);

            assertThatThrownBy(() -> magick.identify(file))
                    .as(unsafe[i])
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("error.image.svgUnsafe");
        }
    }

    @Test
    void refusesAnSvgThatCannotBeRead() throws IOException {
        final Path broken = Files.writeString(folder.resolve("broken-svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect");

        assertThatThrownBy(() -> magick().identify(broken)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void identifiesAcceptedImages() throws IOException {
        final ImageMagick.Info info = magick().identify(image("png", 40, 30));

        assertThat(info.contentType()).isEqualTo("image/png");
        assertThat(info.width()).isEqualTo(40);
        assertThat(info.height()).isEqualTo(30);
    }

    @Test
    void refusesOtherFormatsWhateverTheirName() throws IOException {
        final Path mvg = Files.writeString(folder.resolve("poster.jpg"),
                "push graphic-context\nviewbox 0 0 10 10\nimage over 0,0 0,0 \"text:/etc/passwd\"\npop graphic-context\n",
                StandardCharsets.UTF_8);

        assertThatThrownBy(() -> magick().identify(mvg)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void refusesAFileThatOnlyStartsLikeAnImage() throws IOException {
        final Path broken = folder.resolve("broken");

        Files.write(broken, new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, '<', 's', 'v', 'g'});
        assertThatThrownBy(() -> magick().identify(broken)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void resizesToWebpAndJpeg() throws IOException {
        final ImageMagick magick = magick();
        final Path source = image("png", 400, 300);
        final Path webp = folder.resolve("page.webp");
        final Path jpeg = folder.resolve("page.jpg");

        magick.resize(source, 100, webp);
        magick.resize(source, 100, jpeg);

        assertThat(ImageMagick.sniff(webp)).isEqualTo(ImageMagick.Format.WEBP);
        assertThat(ImageMagick.sniff(jpeg)).isEqualTo(ImageMagick.Format.JPEG);
        assertThat(magick.identify(jpeg).width()).isEqualTo(100);
    }

    @Test
    void readsAGifAndMakesStillVariantsOfIt() throws IOException {
        final ImageMagick magick = magick();
        final Path source = image("gif", 400, 300);
        final Path webp = folder.resolve("gif-page.webp");

        assertThat(magick.identify(source).contentType()).isEqualTo("image/gif");
        magick.resize(source, 100, webp);
        assertThat(ImageMagick.sniff(webp)).isEqualTo(ImageMagick.Format.WEBP);
        assertThat(magick.identify(webp).width()).isEqualTo(100);
    }

    @Test
    void readsATiffAndMakesItsVariants() throws IOException {
        final ImageMagick magick = magick();
        final Path source = image("tiff", 400, 300);
        final Path jpeg = folder.resolve("tiff-page.jpg");

        assertThat(ImageMagick.sniff(source)).isEqualTo(ImageMagick.Format.TIFF);
        assertThat(magick.identify(source).contentType()).isEqualTo("image/tiff");
        magick.resize(source, 100, jpeg);
        assertThat(ImageMagick.sniff(jpeg)).isEqualTo(ImageMagick.Format.JPEG);
        assertThat(magick.identify(jpeg).width()).isEqualTo(100);
    }

    /**
     * A 32 × 16 HEIC made with libheif; ImageMagick reads it through libheif and its libde265 plugin.
     */
    @Test
    void readsAHeicAndMakesItsVariants() throws IOException {
        final ImageMagick magick = magick();
        final Path source = folder.resolve("upload-heic");
        final Path webp = folder.resolve("heic-thumbnail.webp");

        try (var in = java.util.Objects.requireNonNull(getClass().getResourceAsStream("/image.heic"))) {
            Files.write(source, in.readAllBytes());
        }

        final ImageMagick.Info info = magick.identify(source);

        assertThat(info.contentType()).isEqualTo("image/heic");
        assertThat(info.width()).isEqualTo(32);
        assertThat(info.height()).isEqualTo(16);
        magick.resize(source, 320, webp);
        assertThat(ImageMagick.sniff(webp)).isEqualTo(ImageMagick.Format.WEBP);
        assertThat(magick.identify(webp).width()).isEqualTo(32);
    }
}
