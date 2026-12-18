# 青律（Qinly）最小化 R8 / ProGuard 规则
# 保留崩溃堆栈定位所需的源文件与行号属性
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Media3 / ExoPlayer 与 Android 组件边界由库内置 consumer-rules 保护，此处显式兜底关键入口
-keep class com.qinly.music.MainActivity { *; }
-keep class com.qinly.music.playback.PlaybackService { *; }
