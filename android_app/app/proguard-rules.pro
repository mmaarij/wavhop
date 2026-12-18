# wavhop R8 / ProGuard optimization rules

# Keep line numbers & anonymized source filenames so Play Console de-obfuscation works cleanly
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve WorkManager worker class names across upgrades (persisted in WorkManager's SQLite DB)
-keep class com.wavhop.app.service.KeepAliveWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.wavhop.app.service.UpdateCheckWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Eclipse Paho MQTT v3 loads its logger, message catalog, and network module factories via reflection/ServiceLoader
-keep class org.eclipse.paho.client.mqttv3.logging.JSR47Logger { *; }
-keep class org.eclipse.paho.client.mqttv3.internal.ResourceBundleCatalog { *; }
-keep class * implements org.eclipse.paho.client.mqttv3.spi.NetworkModuleFactory { *; }
-keep class org.eclipse.paho.client.mqttv3.internal.nls.** { *; }
-dontwarn org.eclipse.paho.client.mqttv3.**
