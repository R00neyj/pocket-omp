-dontobfuscate
# Started by name from the shell, and everything it reaches by reflection belongs to the framework.
-keep class sh.omp.helper.server.** { *; }
# Reached from native code and by name.
-keep class org.conscrypt.** { *; }
-keep class io.github.muntashirakon.** { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn com.android.org.conscrypt.**
