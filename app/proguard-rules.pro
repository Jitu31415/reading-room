# Release shrinking is disabled (see app/build.gradle.kts). If you turn it on, start from
# NewPipe's own rules: https://github.com/TeamNewPipe/NewPipe/blob/dev/app/proguard-rules.pro
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-dontwarn javax.script.**
