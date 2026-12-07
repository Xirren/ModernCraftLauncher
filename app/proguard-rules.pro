-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

-keep class com.oracle.dalvik.** { *; }
-keep class org.libsdl.app.** { *; }
-keep class com.moderncraft.runtime.** { *; }
-keep class com.bytedance.android.bytehook.** { *; }

-keepclassmembers class * {
    native <methods>;
}
