package com.dep1xar.searchrinth.client.gui;

import com.dep1xar.searchrinth.download.DownloadTask;
import com.dep1xar.searchrinth.download.ModDownloader;
import com.dep1xar.searchrinth.modrinth.ModrinthApi;
import com.dep1xar.searchrinth.modrinth.ModrinthProject;
import com.dep1xar.searchrinth.restart.RestartManager;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

/**
 * Основной экран: строка поиска, список результатов, кнопка скачивания
 * и предложение перезапуска.
 *
 * Сеть здесь не вызывается напрямую — только через пул ModrinthApi,
 * результат возвращается в главный поток через Minecraft.execute().
 */
public class SearchRinthScreen extends Screen {

    private static final int HEADER_HEIGHT = 58;
    private static final int FOOTER_HEIGHT = 36;

    private final Screen previousScreen;

    private EditBox searchBox;
    private Button searchButton;
    private Button downloadButton;
    private Button restartButton;
    private ModListWidget list;

    private List<ModrinthProject> results = Collections.emptyList();
    private Component statusLine = Component.translatable("searchrinth.state.idle");

    /** Текст запроса живёт вне EditBox: init() пересоздаёт виджеты при ресайзе. */
    private String query = "";

    /** Токен запроса: ответы устаревших поисков отбрасываются. */
    private int requestSerial;
    private boolean searching;

    public SearchRinthScreen(Screen previousScreen) {
        super(Component.translatable("searchrinth.screen.title"));
        this.previousScreen = previousScreen;
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;

        this.searchBox = new EditBox(this.font, centerX - 152, 26, 220, 20,
                Component.translatable("searchrinth.search.hint"));
        this.searchBox.setMaxLength(120);
        this.searchBox.setHint(Component.translatable("searchrinth.search.hint"));
        this.searchBox.setValue(this.query);
        this.searchBox.setResponder(value -> this.query = value);
        addRenderableWidget(this.searchBox);

        this.searchButton = Button.builder(
                        Component.translatable("searchrinth.search.button"), b -> runSearch())
                .bounds(centerX + 74, 26, 78, 20)
                .build();
        addRenderableWidget(this.searchButton);

        this.list = new ModListWidget(this.minecraft, this, this.width,
                HEADER_HEIGHT, this.height - FOOTER_HEIGHT);
        addWidget(this.list);

        this.downloadButton = Button.builder(
                        Component.translatable("searchrinth.button.download"), b -> downloadSelected())
                .bounds(centerX - 152, this.height - 28, 100, 20)
                .build();
        this.downloadButton.active = false;
        addRenderableWidget(this.downloadButton);

        this.restartButton = Button.builder(
                        Component.translatable("searchrinth.restart.button"), b -> promptRestart())
                .bounds(centerX - 46, this.height - 28, 140, 20)
                .build();
        this.restartButton.visible = ModDownloader.hasInstalledAnything();
        addRenderableWidget(this.restartButton);

        addRenderableWidget(Button.builder(
                        Component.translatable("gui.done"), b -> onClose())
                .bounds(centerX + 100, this.height - 28, 52, 20)
                .build());

        // Восстанавливаем выдачу при ресайзе окна.
        if (!this.results.isEmpty()) {
            this.list.setProjects(this.results);
        }
        setInitialFocus(this.searchBox);

        // Определение команды запуска поднимает PowerShell — делаем это заранее
        // в фоне, чтобы диалог перезапуска открывался без задержки.
        RestartManager.warmUp();
    }

    void onEntrySelected(ModListWidget.ProjectEntry entry) {
        updateDownloadButton();
    }

    private void updateDownloadButton() {
        ModListWidget.ProjectEntry selected = this.list == null ? null : this.list.getSelected();
        if (selected == null) {
            this.downloadButton.active = false;
            this.downloadButton.setMessage(Component.translatable("searchrinth.button.download"));
            return;
        }

        DownloadTask task = selected.task();
        if (task.isDone()) {
            this.downloadButton.active = false;
            this.downloadButton.setMessage(Component.translatable("searchrinth.button.installed"));
        } else {
            this.downloadButton.active = !task.isBusy();
            this.downloadButton.setMessage(Component.translatable("searchrinth.button.download"));
        }
    }

    /** Запуск поиска: сеть уходит в фоновый пул, GUI не блокируется. */
    private void runSearch() {
        final String text = this.searchBox.getValue().trim();
        final int serial = ++this.requestSerial;

        this.searching = true;
        this.searchButton.active = false;
        this.statusLine = Component.translatable("searchrinth.state.searching");
        this.list.clearProjects();
        this.results = Collections.emptyList();
        updateDownloadButton();

        ModrinthApi.executor().execute(() -> {
            try {
                List<ModrinthProject> hits = ModrinthApi.search(text);
                Minecraft.getInstance().execute(() -> applyResults(serial, hits, null));
            } catch (IOException e) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                Minecraft.getInstance().execute(() -> applyResults(serial, null, message));
            }
        });
    }

    /** Вызывается в главном потоке. */
    private void applyResults(int serial, List<ModrinthProject> hits, String error) {
        if (serial != this.requestSerial) {
            return;    // пришёл ответ на устаревший запрос
        }
        this.searching = false;
        if (this.searchButton != null) {
            this.searchButton.active = true;
        }

        if (error != null) {
            this.statusLine = Component.translatable("searchrinth.state.error", error)
                    .withStyle(ChatFormatting.RED);
            return;
        }

        this.results = hits == null ? Collections.emptyList() : hits;
        if (this.results.isEmpty()) {
            this.statusLine = Component.translatable("searchrinth.state.empty");
        } else {
            this.statusLine = Component.empty();
        }
        if (this.list != null) {
            this.list.setProjects(this.results);
        }
        updateDownloadButton();
    }

    private void downloadSelected() {
        ModListWidget.ProjectEntry selected = this.list.getSelected();
        if (selected == null) {
            return;
        }
        ModrinthProject project = selected.project();
        ModDownloader.install(project.resolveId(), project.displayTitle());
        updateDownloadButton();
    }

    /** Диалог подтверждения перезапуска. */
    private void promptRestart() {
        if (!RestartManager.isSupported()) {
            this.statusLine = Component.translatable("searchrinth.restart.unsupported")
                    .withStyle(ChatFormatting.RED);
            return;
        }

        Component body = Component.translatable("searchrinth.restart.body",
                ModDownloader.installedCount());

        this.minecraft.setScreen(new ConfirmScreen(
                confirmed -> {
                    if (confirmed) {
                        if (!RestartManager.restart()) {
                            this.statusLine = Component.translatable("searchrinth.restart.unsupported")
                                    .withStyle(ChatFormatting.RED);
                            this.minecraft.setScreen(this);
                        }
                    } else {
                        this.minecraft.setScreen(this);
                    }
                },
                Component.translatable("searchrinth.restart.title"),
                body,
                Component.translatable("searchrinth.restart.confirm"),
                Component.translatable("searchrinth.restart.cancel")));
    }

    @Override
    public void tick() {
        super.tick();
        // Кнопки зависят от состояния фоновых задач — обновляем каждый тик.
        updateDownloadButton();
        if (this.restartButton != null) {
            this.restartButton.visible = ModDownloader.hasInstalledAnything();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        this.list.render(graphics, mouseX, mouseY, partialTick);

        graphics.drawCenteredString(this.font, this.title, this.width / 2, 10, 0xFFFFFFFF);

        if (this.statusLine != null && !this.statusLine.getString().isEmpty()) {
            graphics.drawCenteredString(this.font, this.statusLine, this.width / 2, 50, 0xFFA0A0A0);
        }

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // Enter в строке поиска запускает поиск.
        if ((keyCode == 257 || keyCode == 335) && this.searchBox.isFocused() && !this.searching) {
            runSearch();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(this.previousScreen);
    }
}
