package com.dep1xar.searchrinth.client.gui;

import com.dep1xar.searchrinth.SearchRinth;
import com.dep1xar.searchrinth.modrinth.ModrinthApi;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Кэш иконок проектов.
 *
 * Modrinth отдаёт иконки в основном в webp (122 из 158 проектов в выборке;
 * остальное png и один gif). png/gif читает штатный NativeImage, webp — нет,
 * поэтому он идёт через {@link ImageDecoder}.
 *
 * Разделение потоков: скачивание и декодирование (десятки мс на иконку) —
 * в сетевом пуле, а создание текстуры уводится в главный поток, потому что
 * загрузка в GL допустима только там.
 */
public final class IconCache {

    private static final int MAX_ICON_BYTES = 1024 * 1024;
    private static final int MAX_DIMENSION = 512;

    private static final Map<String, ResourceLocation> TEXTURES = new ConcurrentHashMap<>();

    /** Отмечает уже запрошенные проекты: повторно не качаем даже при неудаче. */
    private static final Map<String, Boolean> REQUESTED = new ConcurrentHashMap<>();

    private IconCache() {
    }

    /**
     * @return текстура иконки или null, если она ещё не готова либо недоступна
     */
    public static ResourceLocation get(String projectId, String iconUrl) {
        ResourceLocation existing = TEXTURES.get(projectId);
        if (existing != null) {
            return existing;
        }
        if (REQUESTED.putIfAbsent(projectId, Boolean.TRUE) == null) {
            requestAsync(projectId, iconUrl);
        }
        return null;
    }

    private static void requestAsync(String projectId, String iconUrl) {
        if (iconUrl == null || iconUrl.isBlank()) {
            return;
        }
        // svg растеризовать нечем — единственный формат, который сразу отбрасываем.
        if (iconUrl.toLowerCase(Locale.ROOT).endsWith(".svg")) {
            return;
        }

        ModrinthApi.executor().execute(() -> {
            try {
                HttpResponse<byte[]> response = ModrinthApi.client().send(
                        ModrinthApi.request(iconUrl).build(),
                        HttpResponse.BodyHandlers.ofByteArray());

                if (response.statusCode() != 200) {
                    return;
                }
                byte[] data = response.body();
                if (data.length == 0 || data.length > MAX_ICON_BYTES) {
                    return;
                }

                if (ImageDecoder.isWebp(data)) {
                    // Декодируем здесь же, в фоне: это самая дорогая часть (~13 мс).
                    ImageDecoder.Argb argb = ImageDecoder.decodeWebp(data);
                    if (argb != null) {
                        Minecraft.getInstance().execute(() -> uploadArgb(projectId, argb));
                    }
                } else {
                    Minecraft.getInstance().execute(() -> uploadNative(projectId, data));
                }
            } catch (IOException e) {
                SearchRinth.LOGGER.debug("Icon download failed for {}", projectId);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** png/gif: stb_image внутри NativeImage справляется сам. */
    private static void uploadNative(String projectId, byte[] data) {
        try {
            // NativeImage НЕ закрываем: DynamicTexture держит его в поле pixels
            // и переиспользует при повторной загрузке в GL.
            NativeImage image = NativeImage.read(new ByteArrayInputStream(data));
            if (image.getWidth() > MAX_DIMENSION || image.getHeight() > MAX_DIMENSION) {
                image.close();
                return;
            }
            register(projectId, image);
        } catch (IOException | RuntimeException e) {
            SearchRinth.LOGGER.debug("Icon decode failed for {}", projectId);
        }
    }

    /** webp: пиксели уже разобраны, осталось перелить их в NativeImage. */
    private static void uploadArgb(String projectId, ImageDecoder.Argb argb) {
        try {
            NativeImage image = new NativeImage(NativeImage.Format.RGBA,
                    argb.width(), argb.height(), false);

            int[] pixels = argb.pixels();
            for (int y = 0; y < argb.height(); y++) {
                int row = y * argb.width();
                for (int x = 0; x < argb.width(); x++) {
                    image.setPixelRGBA(x, y, argbToAbgr(pixels[row + x]));
                }
            }
            register(projectId, image);
        } catch (RuntimeException e) {
            SearchRinth.LOGGER.debug("Icon upload failed for {}", projectId);
        }
    }

    /**
     * NativeImage.Format.RGBA хранит пиксель как ABGR в порядке байтов
     * (сверено с FastColor.ABGR32: red() читает младший байт, blue() — третий),
     * а BufferedImage.getRGB отдаёт ARGB. Поэтому меняем R и B местами.
     */
    private static int argbToAbgr(int argb) {
        int a = argb >>> 24;
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (a << 24) | (b << 16) | (g << 8) | r;
    }

    private static void register(String projectId, NativeImage image) {
        DynamicTexture texture = new DynamicTexture(image);
        // Иконки Modrinth приходят 96x96, а рисуются в 28x28. Без линейной
        // фильтрации уменьшение даёт заметный алиасинг. setFilter требует
        // рендер-потока — мы здесь уже в нём.
        texture.setFilter(true, false);
        ResourceLocation location = Minecraft.getInstance().getTextureManager()
                .register("searchrinth_icon_" + sanitize(projectId), texture);
        TEXTURES.put(projectId, location);
    }

    /** ResourceLocation допускает только [a-z0-9_.-] в пути. */
    private static String sanitize(String id) {
        return id.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
    }
}
