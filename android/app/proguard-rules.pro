# Keep UniFFI / JNA bindings intact
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class uniffi.meshchat_ffi.** { *; }
