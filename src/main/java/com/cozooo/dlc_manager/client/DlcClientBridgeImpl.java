package com.cozooo.dlc_manager.client;

import com.cozooo.dlc_manager.client.screen.DlcConfirmScreen;
import com.cozooo.dlc_manager.client.screen.DlcManagerScreen;
import com.cozooo.dlc_manager.client.screen.DlcScreenCompat;
import com.cozooo.dlc_manager.core.control.DlcClientBridge;
import com.cozooo.dlc_manager.platform.DlcTextCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

public final class DlcClientBridgeImpl implements DlcClientBridge.Handler {
    private static final DlcClientBridgeImpl INSTANCE = new DlcClientBridgeImpl();

    private DlcClientBridgeImpl() {
    }

    public static void register() {
        DlcClientBridge.register(INSTANCE);
    }

    @Override
    public void refreshOpenScreen() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return;
        }
        minecraft.execute(DlcManagerScreen::refreshCurrentOpenScreen);
    }

    @Override
    public boolean syncResourcePacks(boolean triggerReload, String source) {
        return DlcClientRuntime.syncResourcePacks(triggerReload, source);
    }

    @Override
    public boolean showToast(String title, String message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return false;
        }
        Component titleText = DlcTextCompat.literal(title == null || title.isBlank()
            ? DlcTextCompat.translatable("dlc_manager.title").getString()
            : title);
        Component bodyText = DlcTextCompat.literal(message == null ? "" : message);
        minecraft.execute(() -> DlcScreenCompat.addOrUpdatePeriodicNotification(
            DlcScreenCompat.toastManager(minecraft),
            titleText,
            bodyText
        ));
        return true;
    }

    @Override
    public boolean sendLocalChat(String message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return false;
        }
        Component component = DlcTextCompat.literal(message == null ? "" : message);
        minecraft.execute(() -> {
            LocalPlayer player = minecraft.player;
            if (player != null) {
                sendPlayerChat(player, component);
            } else {
                DlcScreenCompat.addOrUpdatePeriodicNotification(
                    DlcScreenCompat.toastManager(minecraft),
                    DlcTextCompat.translatable("dlc_manager.title"),
                    component
                );
            }
        });
        return true;
    }

    @Override
    public boolean showRestartDialog(String message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return false;
        }
        Component body = DlcTextCompat.literal(message == null || message.isBlank()
            ? DlcTextCompat.translatable("dlc_manager.message.restart").getString()
            : message);
        minecraft.execute(() -> {
            Screen previous = minecraft.screen;
            minecraft.setScreen(new DlcConfirmScreen(
                accepted -> {
                    if (accepted) {
                        minecraft.stop();
                    } else {
                        minecraft.setScreen(previous);
                    }
                },
                DlcTextCompat.translatable("dlc_manager.title"),
                body,
                DlcTextCompat.translatable("dlc_manager.restart_now"),
                DlcTextCompat.translatable("dlc_manager.restart_later")
            ));
        });
        return true;
    }

    @Override
    public boolean showReloadDialog(String message, Runnable onAfterReload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return false;
        }
        Component body = DlcTextCompat.literal(message == null || message.isBlank()
            ? DlcTextCompat.translatable("dlc_manager.message.reload_prompt").getString()
            : message);
        minecraft.execute(() -> {
            Screen previous = minecraft.screen;
            minecraft.setScreen(new DlcConfirmScreen(
                accepted -> {
                    if (accepted) {
                        DlcClientRuntime.syncResourcePacks(true, "dialog");
                        if (onAfterReload != null) {
                            onAfterReload.run();
                        }
                    }
                    minecraft.setScreen(previous);
                },
                DlcTextCompat.translatable("dlc_manager.title"),
                body,
                DlcTextCompat.translatable("dlc_manager.reload_now"),
                DlcTextCompat.translatable("dlc_manager.reload_later")
            ));
        });
        return true;
    }

    @Override
    public boolean openScreen(String page) {
        return DlcClientRuntime.openUiPageFromCommand(page);
    }

    private static void sendPlayerChat(LocalPlayer player, Component component) {
        //? if >=1.19.2 {
        player.sendSystemMessage(component);
        //?} else {
        /*player.sendMessage(component, net.minecraft.Util.NIL_UUID);
        *///?}
    }
}
