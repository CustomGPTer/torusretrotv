-dontobfuscate
-keep class uk.jj.torusretrotv.emu.Native { *; }
-keep class uk.jj.torusretrotv.emu.NativeCallbacks { *; }
-keepclassmembers class * { @kotlinx.serialization.Serializable *; }
-dontwarn org.slf4j.**
# SMB network folders: the library looks up some classes by name and has optional extras.
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-keep class org.bouncycastle.crypto.** { *; }
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**
-dontwarn org.bouncycastle.**
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.security.auth.**

# .7z archives
-keep class org.apache.commons.compress.archivers.sevenz.** { *; }
-keep class org.tukaani.xz.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
