-keepattributes *Annotation*
-keepclassmembers class * extends androidx.room.RoomDatabase {
    <init>(...);
}
-keep class com.routepulse.driver.data.model.** { *; }
