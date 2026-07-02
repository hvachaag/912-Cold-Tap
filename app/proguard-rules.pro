# Keep kotlinx.serialization generated serializers for the profile model.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.corelink.sniffer.** {
    *** Companion;
}
-keepclasseswithmembers class com.corelink.sniffer.** {
    kotlinx.serialization.KSerializer serializer(...);
}
