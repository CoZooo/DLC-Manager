# Preserve generic signatures, annotations, and stack trace line info for Gson, Kotlin metadata, and debugging.
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,AnnotationDefault,SourceFile,LineNumberTable

# Nucleus Window Runtime & Tao dispatcher (ServiceLoader + JNI callbacks)
-keep class dev.nucleusframework.window.tao.dispatch.TaoMainDispatcherFactory {
    <init>(...);
    public *;
}
-keepnames class dev.nucleusframework.window.tao.dispatch.TaoMainCoroutineDispatcher
-keepnames class dev.nucleusframework.window.tao.dispatch.ImmediateTaoMainDispatcher
-keep class kotlinx.coroutines.internal.MainDispatcherFactory
-keepclassmembers class androidx.compose.ui.input.pointer.AwtCursor {
    public java.awt.Cursor getCursor();
}
-keep class dev.nucleusframework.window.tao.** { *; }
-keep class dev.nucleusframework.webview.** { *; }
-keep class androidx.compose.ui.node.NucleusLayerDamage { *; }
-keep class androidx.compose.ui.graphics.layer.NucleusGraphicsLayerHooks { *; }
-keepclassmembers class androidx.compose.ui.node.GraphicsLayerOwnerLayer {
    int nucleus$contentVersion;
}
-keepclasseswithmembers class dev.nucleusframework.** {
    native <methods>;
}
-dontwarn dev.nucleusframework.angle.**

# Kotlin coroutines
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-keepclassmembers class kotlin.coroutines.SafeContinuation {
    volatile <fields>;
}
-keepclassmembers class kotlinx.coroutines.flow.ReadonlySharedFlow {
    kotlinx.coroutines.Job job;
}
-keepclassmembers class kotlinx.coroutines.flow.ReadonlyStateFlow {
    kotlinx.coroutines.Job job;
}
-dontwarn java.lang.instrument.**
-dontwarn sun.misc.Signal
-dontwarn sun.misc.SignalHandler
-dontwarn java.lang.ClassValue
-dontwarn org.codehaus.mojo.animal_sniffer.**

# kotlinx.serialization (used by Nucleus WebView cookie DTOs and shared JSON models)
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}

# Shared sync protocol models (DlcSyncEndpoint/DlcSyncClient) and legacy JSON DOM loading (DlcUpdateManifest/DlcUpdatePackage)
-keep class com.cozooo.dlc_manager.sync.** { *; }
-keep class com.google.gson.JsonObject { *; }

# Material 2 is excluded from runtimeClasspath; app uses Material 3 only.
-dontwarn org.jetbrains.compose.material.**
-dontwarn androidx.compose.material.**

# Optional/excluded modules referenced by Nucleus (FileKit, spellcheck, non-macOS menu/SF Symbols, GraalVM native-image, Hot Reload, optional modules) and FileOps Helper
-dontwarn io.github.vinceglb.filekit.**
-dontwarn dev.nucleusframework.spellcheck.**
-dontwarn dev.nucleusframework.menu.macos.**
-dontwarn dev.nucleusframework.sfsymbols.**
-dontwarn com.oracle.svm.**
-dontwarn org.graalvm.nativeimage.**
-dontwarn org.graalvm.word.**
-dontwarn org.jetbrains.compose.devtools.**
-dontwarn org.jetbrains.compose.reload.**
-dontwarn dev.nucleusframework.authentication.**
-dontwarn dev.nucleusframework.location.**
-dontwarn dev.nucleusframework.share.**
-dontwarn androidx.compose.ui.graphics.layer.NucleusGraphicsLayerHooks
-dontwarn androidx.compose.ui.node.NucleusLayerDamage
-dontwarn org.slf4j.**
-dontwarn android.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.jsse.**
-dontwarn org.openjsse.**
