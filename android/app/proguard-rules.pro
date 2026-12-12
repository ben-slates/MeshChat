# Keep UniFFI / JNA bindings intact
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class * extends com.sun.jna.Structure { *; }
-keepclassmembers class * extends com.sun.jna.Structure { *; }
-keep class uniffi.meshchat_ffi.** { *; }
-dontwarn com.sun.jna.**
-dontwarn java.awt.**
