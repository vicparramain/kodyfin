# Components named in the manifest are kept by AAPT's rules; nothing is reflected otherwise.

# The cover's root view takes the place of the hidden View.onCloseSystemDialogs(String), which the
# platform calls by name: R8 sees no caller and would rename or drop it.
-keep class com.kodyfin.home.home.Cover$Root {
    public void onCloseSystemDialogs(java.lang.String);
}
