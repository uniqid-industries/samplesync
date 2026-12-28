# Names stay as they are, so a stack trace can be read. The rest of the app may be made smaller and faster.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
# JSch finds its classes by name, and MpcKex is one of them. It stays whole.
-keep class com.jcraft.** { *; }
-keep class com.uniqidindustries.samplesync.MpcKex { *; }
# Optional parts of JSch that the app doesn't use: compression and Kerberos. Anything else that is missing has to fail the build.
-dontwarn com.jcraft.jzlib.**
-dontwarn org.ietf.jgss.**
# Parts of AndroidX Window that foldable phones bring themselves, where they exist.
-dontwarn androidx.window.extensions.**
