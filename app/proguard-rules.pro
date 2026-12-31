# ParcelHatch: the shell UserService is instantiated by name by the Shevery/Shizuku
# server in its own process; R8 must not rename or strip it or its
# constructors (the demo marks the Context constructor @Keep for this).
-keep class app.parcelhatch.InstallUserService {
    <init>();
    <init>(android.content.Context);
}
-keep class app.parcelhatch.IInstallService { *; }
-keep class app.parcelhatch.IInstallService$Stub { *; }
-keep class app.parcelhatch.IInstallService$Stub$Proxy { *; }
# Shevery native API entry points are reached through the provider and
# binder callbacks by name.
-keep class com.hamondev.shevery.api.SheveryProvider { <init>(); }
-dontwarn org.robolectric.**
# Shizuku legacy provider is reached through the binder by name.
-keep class rikka.shizuku.ShizukuProvider { <init>(); }
