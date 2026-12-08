# J2V8 crosses the Java/native boundary through JNI method names.
# Keep the binding intact while R8 removes unrelated app/framework code.
-keep class com.eclipsesource.v8.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
