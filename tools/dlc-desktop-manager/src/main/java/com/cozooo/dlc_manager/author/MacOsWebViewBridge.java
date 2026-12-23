package com.cozooo.dlc_manager.author;

import dev.nucleusframework.webview.web.NativeWebView;
import dev.nucleusframework.webview.web.macos.MacOsWebKitNativeWebView;
import dev.nucleusframework.window.tao.NucleusPlatformView;
import dev.nucleusframework.window.tao.ffi.NativeTaoBridge;

final class MacOsWebViewBridge {
    private MacOsWebViewBridge() {
    }

    static boolean isCreated(NativeWebView webView) {
        return webView instanceof MacOsWebKitNativeWebView mac && mac.isCreated();
    }

    static NucleusPlatformView asPlatformViewOrNull(NativeWebView webView) {
        if (webView instanceof MacOsWebKitNativeWebView mac && mac.isCreated()) {
            return mac.asPlatformView();
        }
        return null;
    }

    static void setCursorIcon(long windowHandle, int iconCode) {
        if (windowHandle != 0L && NativeTaoBridge.INSTANCE.isLoaded()) {
            NativeTaoBridge.INSTANCE.setCursorIcon(windowHandle, iconCode);
        }
    }
}
