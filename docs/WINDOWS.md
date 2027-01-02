# Windows 窗口与标题栏

普通窗口采用系统圆角，标题栏轻微渐变使用当前主题的表面色和强调色。最大化时使用直角，恢复时重新应用圆角。搜索框、窗口按钮和标题栏高度遵循 [桌面设计](DESIGN.md#全库搜索与窗口栏)。

- 点击最大化按钮或双击标题栏的空白区域、应用名称，均切换同一个 Compose `WindowPlacement`。双击按系统的点击计数判断，在拖动处理前拦截第二次按下。单次拖动仍由 Compose 处理。搜索框与窗口按钮独立响应，保留原来的键盘和读屏语义。
- 最大化前对当前显示器扣除任务栏等系统预留区域，将虚拟桌面坐标传给 [Frame.setMaximizedBounds](https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/java/awt/Frame.html#setMaximizedBounds(java.awt.Rectangle))。负坐标和 DPI 换算由 [JDK 21 Windows 实现](https://github.com/openjdk/jdk21u/blob/master/src/java.desktop/windows/classes/sun/awt/windows/WFramePeer.java) 处理。
- Windows 11 优先通过已有的 JNA 请求 [DWM 窗口圆角](https://learn.microsoft.com/windows/apps/desktop/modernize/ui/apply-rounded-corners)。系统保留最终显示决定权，例如贴靠、远程会话或虚拟机可能关闭圆角。系统不支持该属性时，在允许异形窗口的设备上使用 8 个逻辑像素的圆角。两种方式均不可用时保留矩形窗口。
- Linux 共用标题栏双击处理，由桌面窗口管理器决定最大化范围。macOS 保留原生标题栏行为。

## 验收

`WindowHeaderTest` 覆盖双击、搜索与窗口按钮，`WindowLayoutTest` 覆盖工作区与普通窗口尺寸保存，`CanvasNavigationTest` 检查搜索布局。Windows 实机还需检查下列操作。

1. 在浅色、暗色、樱花主题下切换普通与最大化窗口，检查圆角、渐变、按钮对比度和边缘缩放。
2. 将普通窗口拖到不同缩放比例的副屏，双击标题栏，确认窗口铺满当前工作区且未遮住任务栏。再双击还原，检查位置和尺寸。
3. 在搜索框中双击选词，检查窗口尺寸未变。通过按钮最大化、最小化、从任务栏恢复并还原，确认普通尺寸不丢失。
