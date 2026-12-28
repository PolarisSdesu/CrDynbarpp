# songyuan OS4.0.100.4.XGNCNXM 灵动岛静态分析

来源为 product/app/MIUISystemUIPlugin/MIUISystemUIPlugin.apk，包名 miui.systemui.plugin。product、system、system_ext、mi_ext、mi_product 均通过 OTA 清单 SHA-256 校验。主 SystemUI 位于 system_ext/priv-app/MiuiSystemUI。MIUINotificationCenter 包含焦点通知设置和引导。以下是插件 DEX 的静态分析，trace 文件为方法指令，非原始 Kotlin 源码。

## 手势

- DynamicIslandWindowView 分发触摸，DynamicIslandTouchInteractor 处理拦截、按压、拖动和松手。移动时调用 dispatchSwipe，松手停止跟手并按方向、距离、窗口状态分支。未满足切换条件时存在 resetSwipe 路径。
- 起拖容差取 ViewConfiguration.getScaledTouchSlop()。松手距离取 island_swipe_threshold，默认 50dp，按密度转换成像素。水平分支要求 abs(dx) 严格大于阈值。当前项目测试机密度 3.5 时对应 175px。
- dx = 当前 X - 按下 X。左到右布局中正值朝小岛侧，发送 SwipeRight，负值发送 SwipeLeft。RTL 反转。事件名称代表逻辑方向，最终目标取决于当前状态。
- IslandSwipeAnimator 按目标区分大岛到小岛或隐藏、小岛到大岛或隐藏。小岛隐藏还有临时隐藏路线。展开态另有向左、向上动画。大岛转小岛同时控制容器 X、Y、左右裁切进度和大岛透明度。
- 大岛转小岛跟手时，r = 0.14 × abs(int(dx) / int(屏幕宽度 / 2))，大岛透明度 = max(0.2, 1 - 0.8 × r / 0.14)。这条曲线描述拖动阶段，松手另有复位或状态切换动画。
- 向上滑动存在 collapse 分支。小窗拖动使用 DynamicIslandContentFakeView 和 Y 速度，不能把该速度判断当成横滑阈值。

## 点击

- performPressed 负责按压反馈。performClick 进入 DynamicIslandContentView.onIslandClick，检查 canClick、当前状态和窗口动画，并根据内容选择 ClickDynamicIsland、Collapse 或打开应用。打开应用分支读取 miui.pending.intent，检查屏幕固定状态。
- performLongClick 根据大岛、小岛和临时显示状态选取对象，调用 DynamicIslandWindowView.onLongPress，再交给内容控制器。另有国际版、平板等条件。
- 主要动画框架是 MIUIX Folme。位移、裁切、透明度由状态驱动。当前项目可借鉴方向映射、距离判定和多属性联动，具体状态与 crDroid 的事件模型对接。

## 核对入口

- trace/DynamicIslandTouchInteractor--onTouchEvent-21553.txt
- trace/DynamicIslandWindowView--isSwipeTowardsSmallIsland-22499.txt
- trace/DynamicIslandTouchConstantsRepository$special$$inlined$map$2$2--emit-21409.txt
- trace/IslandSwipeAnimator--onSwipeBigToSmallAnimation-17697.txt
- trace/IslandSwipeAnimator--ratio-17703.txt
- trace/IslandSwipeAnimator--calculateSwipeAlpha-17688.txt
- trace/DynamicIslandContentView--onIslandClick-23784.txt
- trace/DynamicIslandTouchInteractor--performLongClick-21555.txt
