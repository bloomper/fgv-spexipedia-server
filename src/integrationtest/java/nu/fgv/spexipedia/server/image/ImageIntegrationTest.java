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

import nu.fgv.spexipedia.server.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.web.client.HttpClientErrorException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Image uploads (5.10 of the spec): authors only, images only, variants made at once.
 */
class ImageIntegrationTest extends AbstractIntegrationTest {

    private static byte[] png() throws Exception {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        ImageIO.write(new BufferedImage(1600, 900, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private Map<?, ?> upload(final String user, final byte[] content, final String name) {
        final MultipartBodyBuilder body = new MultipartBodyBuilder();

        body.part("file", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return name;
            }
        });
        return http().post().uri("/api/images?kind=POSTER")
                .header(HttpHeaders.AUTHORIZATION, token(user))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body.build())
                .retrieve()
                .body(Map.class);
    }

    @Test
    void anAuthorsUploadGetsVariantsNoWiderThanTheOriginal() throws Exception {
        final Map<?, ?> image = upload(AUTHOR, png(), "affisch.png");

        assertThat(image.get("width")).isEqualTo(1600);
        assertThat((String) image.get("pageUrl")).endsWith("/page.webp");
        assertThat(image.get("svgUrl")).isNull();
        assertThat(DATA.resolve("media/images/" + image.get("id") + "/image.svg")).doesNotExist();
        for (final String variant : new String[]{"thumbnail.webp", "page.webp", "full.webp", "page.jpg"}) {
            assertThat(DATA.resolve("media/images/" + image.get("id") + "/" + variant)).exists();
        }

        final BufferedImage full = ImageIO.read(DATA.resolve("media/images/" + image.get("id") + "/full.jpg").toFile());

        assertThat(full.getWidth()).isEqualTo(1600);
        assertThat(Files.size(DATA.resolve("media/images/" + image.get("id") + "/thumbnail.jpg"))).isPositive();
    }

    @Test
    void membersMayNotUploadAndNonImagesAreRefused() {
        assertThatThrownBy(() -> upload(MEMBER, new byte[]{1, 2, 3}, "x.png"))
                .isInstanceOfSatisfying(HttpClientErrorException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(() -> upload(AUTHOR, "inte en bild".getBytes(), "x.png"))
                .isInstanceOfSatisfying(HttpClientErrorException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
    }

    @Test
    void anSvgIsPublishedAsItIsBesideItsVariantsAndOneWithAScriptIsRefused() throws Exception {
        final String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 40 20\"><rect width=\"40\" height=\"20\" fill=\"#36c\"/></svg>";
        final Map<?, ?> image = upload(AUTHOR, svg.getBytes(StandardCharsets.UTF_8), "logo.svg");

        assertThat(image.get("width")).isEqualTo(2560);
        assertThat(image.get("height")).isEqualTo(1280);
        for (final String variant : new String[]{"thumbnail.webp", "page.webp", "full.webp", "page.jpg"}) {
            assertThat(DATA.resolve("media/images/" + image.get("id") + "/" + variant)).exists();
        }
        assertThat(ImageIO.read(DATA.resolve("media/images/" + image.get("id") + "/thumbnail.jpg").toFile()).getWidth()).isEqualTo(320);
        assertThat((String) image.get("svgUrl")).endsWith("/images/" + image.get("id") + "/image.svg");
        assertThat(DATA.resolve("media/images/" + image.get("id") + "/image.svg")).hasContent(svg);

        final String script = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>";

        assertThatThrownBy(() -> upload(AUTHOR, script.getBytes(StandardCharsets.UTF_8), "logo.svg"))
                .isInstanceOfSatisfying(HttpClientErrorException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
    }

    @Test
    void aPosterReachesTheFeedAsAPageAndAThumbnailAddressAndARevivalTakesItsOriginals() throws Exception {
        final String spex = createSpex("1984", "Lasse-Maja", null);
        final String revival = graphQl(EDITOR).document("mutation($p: ID!) { spexRevivalCreate(parentId: $p, year: \"1994\") { id } }")
                .variable("p", spex).execute().path("spexRevivalCreate.id").entity(String.class).get();
        final Object image = upload(AUTHOR, png(), "affisch.png").get("id");

        graphQl(EDITOR).document("mutation($id: ID!, $image: ID) { spexSetPoster(id: $id, imageId: $image) { id } }")
                .variable("id", spex).variable("image", image).execute();

        final List<Map<String, Object>> changes = graphQlWithToken(serviceToken("fgv-archive-service"))
                .document("{ baseDataChanges(first: 100) { changes { id spex { posterUrl posterThumbnailUrl } } } }").execute()
                .path("baseDataChanges.changes").entityList(new org.springframework.core.ParameterizedTypeReference<Map<String, Object>>() {
                }).get();

        for (final String id : List.of(spex, revival)) {
            final Map<?, ?> latest = (Map<?, ?>) changes.stream().filter(change -> id.equals(change.get("id"))).toList().getLast().get("spex");

            assertThat((String) latest.get("posterUrl")).endsWith("/images/" + image + "/page.jpg");
            assertThat((String) latest.get("posterThumbnailUrl")).endsWith("/images/" + image + "/thumbnail.jpg");
        }
    }
}
