package com.dep1xar.searchrinth.client;

import com.dep1xar.searchrinth.SearchRinth;
import com.dep1xar.searchrinth.client.gui.SearchRinthScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/**
 * Регистрация клавиши и её обработка.
 *
 * Клавиша появляется в Настройки -> Управление -> категория SearchRinth,
 * так что биндится под себя без правки кода.
 */
public final class KeyBindings {

    /** Дефолт — M (свободна в ваниле); контекст IN_GAME, чтобы не конфликтовать с GUI. */
    public static final KeyMapping OPEN_SEARCH = new KeyMapping(
            "key.searchrinth.open",
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_M,
            "key.categories.searchrinth");

    private KeyBindings() {
    }

    /** Mod-шина: регистрация маппинга на этапе клиентской инициализации. */
    @Mod.EventBusSubscriber(modid = SearchRinth.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class ModBus {
        private ModBus() {
        }

        @SubscribeEvent
        public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
            event.register(OPEN_SEARCH);
        }
    }

    /** Forge-шина: реакция на нажатие в игровом тике. */
    @Mod.EventBusSubscriber(modid = SearchRinth.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
    public static final class ForgeBus {
        private ForgeBus() {
        }

        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) {
                return;
            }

            Minecraft mc = Minecraft.getInstance();
            // Экран открываем только когда никакой другой GUI не активен.
            if (mc.screen != null) {
                return;
            }

            // consumeClick осушает очередь нажатий — иначе экран откроется повторно.
            while (OPEN_SEARCH.consumeClick()) {
                mc.setScreen(new SearchRinthScreen(null));
            }
        }
    }
}
