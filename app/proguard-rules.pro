# R8 only drops unused Bouncy Castle classes; our code and JSch stay whole and readable.
-dontobfuscate
-dontoptimize
-keep class com.jcraft.** { *; }
-keep class com.uniqidindustries.** { *; }
# Optional parts of JSch that the app doesn't use: compression and Kerberos. Anything else that is missing has to fail the build.
-dontwarn com.jcraft.jzlib.**
-dontwarn org.ietf.jgss.**
