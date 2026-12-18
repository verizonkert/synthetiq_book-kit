# Keep kotlinx.serialization models and QuickJS bindings
-keepattributes *Annotation*
-keepclassmembers class dev.synthetiq.bookkit.model.** { *; }
-keep class dev.synthetiq.bookkit.model.**$$serializer { *; }
-keep class com.dokar.quickjs.** { *; }
