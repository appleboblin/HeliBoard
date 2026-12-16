# The native layer looks up these classes and members by name through JNI, so
# R8 must keep them even though no Java or Kotlin code constructs or calls them.
-keep class helium314.keyboard.model.NativeWord {
    <init>(byte[], double);
}
-keepclasseswithmembernames,includedescriptorclasses class helium314.keyboard.model.** {
    native <methods>;
}
