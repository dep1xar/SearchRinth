package com.dep1xar.searchrinth.client.gui;

import com.dep1xar.searchrinth.download.DownloadState;
import com.dep1xar.searchrinth.download.DownloadTask;
import com.dep1xar.searchrinth.download.ModDownloader;
import com.dep1xar.searchrinth.modrinth.ModrinthProject;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Locale;

/**
 * Список результатов поиска. Каждая строка сама рисует свой прогресс скачивания,
 * читая атомарные счётчики DownloadTask — без блокировок в рендер-потоке.
 */
public class ModListWidget extends ObjectSelectionList<ModListWidget.ProjectEntry> {

    static final int ENTRY_HEIGHT = 36;
    private static final int ICON_SIZE = 28;

    private static final int COLOR_TITLE = 0xFFFFFFFF;
    private static final int COLOR_DESC = 0xFFA0A0A0;
    private static final int COLOR_META = 0xFF808080;
    private static final int COLOR_BAR_BG = 0xFF2B2B2B;
    private static final int COLOR_BAR_FILL = 0xFF1BD96A;   // зелёный Modrinth
    private static final int COLOR_BAR_BORDER = 0xFF101010;
    private static final int COLOR_PLACEHOLDER = 0xFF3A3A3A;

    private final SearchRinthScreen parent;

    public ModListWidget(Minecraft minecraft, SearchRinthScreen parent, int width, int top, int bottom) {
        super(minecraft, width, bottom - top, top, bottom, ENTRY_HEIGHT);
        this.parent = parent;
        setRenderBackground(false);
    }

    public void setProjects(List<ModrinthProject> projects) {
        clearEntries();
        for (ModrinthProject project : projects) {
            addEntry(new ProjectEntry(project));
        }
        setScrollAmount(0.0D);
    }

    public void clearProjects() {
        clearEntries();
    }

    @Override
    public int getRowWidth() {
        return this.width - 24;
    }

    @Override
    protected int getScrollbarPosition() {
        return this.x1 - 8;
    }

    /** Одна строка = один проект Modrinth. */
    public class ProjectEntry extends ObjectSelectionList.Entry<ProjectEntry> {

        private final ModrinthProject project;
        private final DownloadTask task;

        ProjectEntry(ModrinthProject project) {
            this.project = project;
            this.task = ModDownloader.taskFor(project.resolveId());
        }

        public ModrinthProject project() {
            return project;
        }

        public DownloadTask task() {
            return task;
        }

        @Override
        public Component getNarration() {
            return Component.literal(project.displayTitle());
        }

        @Override
        public void render(GuiGraphics graphics, int index, int top, int left, int rowWidth, int rowHeight,
                           int mouseX, int mouseY, boolean hovered, float partialTick) {

            var font = Minecraft.getInstance().font;

            // Иконка (или плейсхолдер, если Modrinth отдал webp).
            int iconX = left + 2;
            int iconY = top + (rowHeight - ICON_SIZE) / 2;
            ResourceLocation icon = IconCache.get(project.resolveId(), project.icon_url);
            if (icon != null) {
                graphics.blit(icon, iconX, iconY, 0, 0.0F, 0.0F, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE);
            } else {
                graphics.fill(iconX, iconY, iconX + ICON_SIZE, iconY + ICON_SIZE, COLOR_PLACEHOLDER);
            }

            int textLeft = iconX + ICON_SIZE + 6;
            int textRight = left + rowWidth - 4;
            int available = Math.max(20, textRight - textLeft);

            // Заголовок + автор.
            String title = font.plainSubstrByWidth(project.displayTitle(), available - 60);
            graphics.drawString(font, title, textLeft, top + 3, COLOR_TITLE, false);

            String author = "by " + project.displayAuthor();
            int authorWidth = font.width(author);
            graphics.drawString(font, author, textRight - authorWidth, top + 3, COLOR_META, false);

            // Вторая строка: либо описание, либо статус загрузки с ползунком.
            DownloadState state = task.state();
            if (state == DownloadState.IDLE) {
                String desc = font.plainSubstrByWidth(project.displayDescription(), available);
                graphics.drawString(font, desc, textLeft, top + 14, COLOR_DESC, false);

                String downloads = Component.translatable("searchrinth.entry.downloads",
                        formatDownloads(project.downloads)).getString();
                graphics.drawString(font, downloads, textLeft, top + 25, COLOR_META, false);
            } else {
                renderProgress(graphics, textLeft, top, available, state);
            }
        }

        /** Ползунок скачивания + текстовый статус. Все значения читаются атомарно. */
        private void renderProgress(GuiGraphics graphics, int textLeft, int top, int available,
                                    DownloadState state) {
            var font = Minecraft.getInstance().font;

            Component status = statusText(state);
            graphics.drawString(font, status, textLeft, top + 14, statusColor(state), false);

            int barTop = top + 25;
            int barHeight = 6;
            int barWidth = Math.min(available, 200);
            int barLeft = textLeft;

            graphics.fill(barLeft - 1, barTop - 1, barLeft + barWidth + 1, barTop + barHeight + 1, COLOR_BAR_BORDER);
            graphics.fill(barLeft, barTop, barLeft + barWidth, barTop + barHeight, COLOR_BAR_BG);

            float progress = task.progress();
            if (state == DownloadState.DONE) {
                progress = 1.0F;
            }

            if (progress >= 0.0F) {
                int filled = Math.round(barWidth * progress);
                if (filled > 0) {
                    graphics.fill(barLeft, barTop, barLeft + filled, barTop + barHeight, COLOR_BAR_FILL);
                }
            } else if (state == DownloadState.DOWNLOADING || state == DownloadState.RESOLVING) {
                // Размер неизвестен — бегунок-индикатор вместо ложного процента.
                int knob = Math.max(12, barWidth / 6);
                long phase = (System.currentTimeMillis() / 6L) % Math.max(1, (barWidth + knob));
                int knobLeft = (int) (barLeft + phase - knob);
                int drawLeft = Math.max(barLeft, knobLeft);
                int drawRight = Math.min(barLeft + barWidth, knobLeft + knob);
                if (drawRight > drawLeft) {
                    graphics.fill(drawLeft, barTop, drawRight, barTop + barHeight, COLOR_BAR_FILL);
                }
            }
        }

        private Component statusText(DownloadState state) {
            return switch (state) {
                case RESOLVING -> Component.translatable("searchrinth.status.resolving");
                case DOWNLOADING -> {
                    float p = task.progress();
                    yield p < 0.0F
                            ? Component.translatable("searchrinth.status.resolving")
                            : Component.translatable("searchrinth.status.downloading", task.percent());
                }
                case VERIFYING -> Component.translatable("searchrinth.status.verifying");
                case DONE -> Component.translatable("searchrinth.status.done")
                        .withStyle(ChatFormatting.GREEN);
                case FAILED -> failureText();
                default -> Component.empty();
            };
        }

        private Component failureText() {
            String error = task.error();
            if ("no_version".equals(error)) {
                return Component.translatable("searchrinth.status.no_version")
                        .withStyle(ChatFormatting.RED);
            }
            return Component.translatable("searchrinth.status.failed", error == null ? "?" : error)
                    .withStyle(ChatFormatting.RED);
        }

        private int statusColor(DownloadState state) {
            return switch (state) {
                case DONE -> 0xFF1BD96A;
                case FAILED -> 0xFFFF5555;
                default -> COLOR_DESC;
            };
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button == 0) {
                ModListWidget.this.setSelected(this);
                parent.onEntrySelected(this);
                return true;
            }
            return false;
        }
    }

    private static String formatDownloads(long value) {
        if (value >= 1_000_000L) {
            return String.format(Locale.ROOT, "%.1fM", value / 1_000_000.0D);
        }
        if (value >= 1_000L) {
            return String.format(Locale.ROOT, "%.1fK", value / 1_000.0D);
        }
        return Long.toString(value);
    }
}
