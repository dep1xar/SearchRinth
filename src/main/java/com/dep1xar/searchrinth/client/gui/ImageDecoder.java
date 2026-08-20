package com.dep1xar.searchrinth.client.gui;

import com.dep1xar.searchrinth.SearchRinth;
import com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi;

import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;

/**
 * Декодер иконок Modrinth.
 *
 * Modrinth отдаёт иконки в webp формата VP8L (lossless) — проверено на выборке:
 * 60 из 60 файлов VP8L, а сам webp встречается у 122 из 158 проектов. Ни stb_image
 * внутри NativeImage, ни ImageIO из JDK его не читают, поэтому для webp
 * используется чистый Java-декодер TwelveMonkeys (упакован внутрь мода
 * с перепакованными пакетами).
 *
 * PNG/GIF отдаём штатному NativeImage.read — он это умеет и работает быстрее.
 */
final class ImageDecoder {

    /**
     * SPI создаём напрямую, а не через ImageIO.read: реестр ImageIO глобальный
     * на всю JVM, и регистрация в нём влияла бы на другие моды.
     */
    private static final WebPImageReaderSpi WEBP_SPI = new WebPImageReaderSpi();

    private ImageDecoder() {
    }

    /** Простые пиксели в формате ARGB + размеры. */
    record Argb(int width, int height, int[] pixels) {
    }

    /** RIFF....WEBP — сигнатура контейнера; на расширение в URL не полагаемся. */
    static boolean isWebp(byte[] data) {
        return data.length >= 12
                && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P';
    }

    /**
     * Декодирует webp в ARGB-пиксели.
     *
     * @return null, если формат не распознан
     */
    static Argb decodeWebp(byte[] data) throws IOException {
        ImageReader reader = WEBP_SPI.createReaderInstance(null);
        try (MemoryCacheImageInputStream in =
                     new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(in, true, true);
            BufferedImage image = reader.read(0, null);
            if (image == null) {
                return null;
            }

            int w = image.getWidth();
            int h = image.getHeight();
            if (w <= 0 || h <= 0 || w > 512 || h > 512) {
                return null;
            }

            int[] pixels = image.getRGB(0, 0, w, h, null, 0, w);
            return new Argb(w, h, pixels);
        } catch (RuntimeException e) {
            // Битый файл не должен ронять поток загрузки.
            SearchRinth.LOGGER.debug("WebP decode error", e);
            return null;
        } finally {
            reader.dispose();
        }
    }
}
