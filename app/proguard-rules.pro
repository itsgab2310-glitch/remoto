# BouncyCastle (Android TV client certificate generation) uses reflection to load
# algorithm implementations by class name; keep it intact.
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# Protobuf-lite messages are accessed reflectively by the runtime (field names).
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }

# OkHttp / Okio optional platform integrations.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
