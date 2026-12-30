# Keep Shizuku compatibility binder container for cross-process Parcelable transport.
-keepnames class roro.stellar.shizuku.BinderContainer
-keepclassmembers class roro.stellar.shizuku.BinderContainer {
    public static final android.os.Parcelable$Creator CREATOR;
}
