# ML Kit finds its own parts by name at start-up, but its rules don't keep the constructors. Without
# them reading a receipt silently does nothing, and only in the release build.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
