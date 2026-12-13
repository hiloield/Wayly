# Защита и обфускация release-сборки «Умная карта Уральска»
-repackageclasses 'kz.uralsk.o'
-allowaccessmodification
-optimizationpasses 3

# Удаление отладочных логов в release
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Сохранение нативных методов 2ГИС SDK
-keep class ru.dgis.sdk.** { *; }
-dontwarn ru.dgis.sdk.**
