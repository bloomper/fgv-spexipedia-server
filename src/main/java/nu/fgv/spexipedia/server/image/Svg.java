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

import com.github.weisj.jsvg.SVGDocument;
import com.github.weisj.jsvg.parser.DocumentLimits;
import com.github.weisj.jsvg.parser.LoaderContext;
import com.github.weisj.jsvg.parser.SVGLoader;
import com.github.weisj.jsvg.parser.resources.ResourcePolicy;
import com.github.weisj.jsvg.view.FloatSize;
import com.github.weisj.jsvg.view.ViewBox;
import nu.fgv.spexipedia.server.util.error.BadRequestException;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * SVG images: told by their root element, checked and rasterized in the JVM (JSVG), never by ImageMagick.
 * <p>
 * An SVG is refused when it has active content, by the rules Spexregister uses for its images (scripts, {@code on*}
 * event handlers, {@code foreignObject}, {@code iframe}, {@code embed}, {@code object}, {@code javascript:} and
 * entities), and also when it has a DOCTYPE, an external reference (a {@code href} or {@code url()} other than a
 * fragment of the document or an embedded PNG, JPEG or GIF) or a CSS {@code @import}. The original is never served,
 * so this is the first line; the second is the rasterizer, which runs no script, reads no DTD or external entity and
 * loads no external resource ({@link ResourcePolicy#DENY_EXTERNAL}), within JSVG's limits for nesting, {@code <use>}
 * and paths.
 * <p>
 * A vector has no size of its own: the image's width and height are those of its largest variant (the SVG's size,
 * or view box, fitted to {@link ImageSize#FULL}), and each variant is rendered at its own size, never upscaled from a
 * smaller one.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
final class Svg {

    static final String CONTENT_TYPE = "image/svg+xml";
    /**
     * SVG is text: larger than this is no drawing anyone uploads.
     */
    static final long MAX_BYTES = 10L * 1024 * 1024;

    static final int SNIFF_BYTES = 4096;
    private static final Pattern ROOT = Pattern.compile(
            "^\\uFEFF?\\s*(<\\?xml[^>]*\\?>\\s*)?((<!--.*?-->|<!DOCTYPE[^>\\[]*(\\[.*?])?\\s*>)\\s*)*<svg[\\s>/]",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    /**
     * Spexregister's rules (FileUtil), also with a namespace prefix ({@code <svg:script>}).
     */
    private static final Pattern ACTIVE_CONTENT = Pattern.compile(
            "<\\s*([\\w.-]+:)?(script|foreignObject|iframe|embed|object)\\b|\\son\\w+\\s*=|javascript\\s*:|<!ENTITY",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DOCTYPE = Pattern.compile("<!DOCTYPE", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXTERNAL_REFERENCE = Pattern.compile(
            "\\bhref\\s*=\\s*([\"'])\\s*(?!#|data:image/(png|jpeg|gif)[;,])"
                    + "|url\\s*\\(\\s*([\"']\\s*)?(?!#|data:image/(png|jpeg|gif)[;,])"
                    + "|@import",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ENCODING = Pattern.compile(
            "^\\uFEFF?\\s*<\\?xml[^>]*\\bencoding\\s*=\\s*[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE);

    private static final LoaderContext LOADER = LoaderContext.builder()
            .externalResourcePolicy(ResourcePolicy.DENY_EXTERNAL)
            .documentLimits(DocumentLimits.DEFAULT)
            .build();

    private Svg() {
    }

    /**
     * Whether the file starts like an SVG document (comments, an XML declaration and a DOCTYPE may come first).
     */
    static boolean sniff(final byte[] head) {
        return ROOT.matcher(new String(head, 0, Math.min(head.length, SNIFF_BYTES), StandardCharsets.UTF_8)).find();
    }

    /**
     * The document's text, when it is safe to rasterize.
     *
     * @throws BadRequestException {@code error.image.svgUnsafe} for active content, a DOCTYPE or an external
     *                             reference; {@code error.image.unreadable} for text that is not UTF-8;
     *                             {@code error.image.svgTooLarge} past {@link #MAX_BYTES}
     */
    static String requireSafe(final Path file) {
        final byte[] bytes;

        try {
            if (Files.size(file) > MAX_BYTES) {
                throw new BadRequestException("error.image.svgTooLarge");
            }
            bytes = Files.readAllBytes(file);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }

        final String text;

        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (final CharacterCodingException e) {
            throw new BadRequestException("error.image.unreadable");
        }

        final var encoding = ENCODING.matcher(text);

        // The checks read UTF-8; a parser told otherwise would read something else
        if (encoding.find() && !encoding.group(1).equalsIgnoreCase("UTF-8") && !encoding.group(1).equalsIgnoreCase("US-ASCII")) {
            throw new BadRequestException("error.image.unreadable");
        }
        if (ACTIVE_CONTENT.matcher(text).find() || DOCTYPE.matcher(text).find() || EXTERNAL_REFERENCE.matcher(text).find()) {
            throw new BadRequestException("error.image.svgUnsafe");
        }
        return text;
    }

    private static SVGDocument load(final String text) {
        final SVGDocument document = new SVGLoader().load(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), null, LOADER);

        if (document == null) {
            throw new BadRequestException("error.image.unreadable");
        }
        return document;
    }

    /**
     * Checks the file and gives its width and height as an image: its size fitted to {@code size} pixels.
     *
     * @throws BadRequestException when it is unsafe or unreadable
     */
    static int[] identify(final Path file, final int size) {
        return fit(load(requireSafe(file)).size(), size);
    }

    /**
     * Renders the file no wider or taller than {@code size} as PNG (with transparency) to {@code target}.
     */
    static void rasterize(final Path file, final int size, final Path target) {
        final SVGDocument document = load(requireSafe(file));
        final int[] dimensions = fit(document.size(), size);
        final BufferedImage image = new BufferedImage(dimensions[0], dimensions[1], BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = image.createGraphics();

        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            document.render(null, graphics, new ViewBox(0, 0, dimensions[0], dimensions[1]));
        } finally {
            graphics.dispose();
        }
        try {
            ImageIO.write(image, "png", target.toFile());
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The SVG's size (from its width and height, else its view box) scaled to fit {@code size} pixels.
     */
    private static int[] fit(final FloatSize natural, final int size) {
        final double width = natural.getWidth();
        final double height = natural.getHeight();

        if (!(width > 0) || !(height > 0) || !Double.isFinite(width) || !Double.isFinite(height)) {
            throw new BadRequestException("error.image.unreadable");
        }

        final double scale = size / Math.max(width, height);

        return new int[]{Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale))};
    }
}
