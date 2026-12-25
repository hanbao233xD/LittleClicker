# LittleClicker 模块说明

最后更新：2026-12-25

## 1. 构建模块（Gradle）
- 作用：管理 Android App 编译、依赖与 Compose 构建能力。
- 实现方法：
  - 文件：`app/build.gradle.kts`
  - 开启 `buildFeatures.compose = true`。
  - 接入 Compose BOM、`activity-compose`、`material3`、`navigation-compose`。
  - 接入第三方 UI：`top.yukonga.miuix.kmp:miuix-android`。
  - 接入 JSON：`com.google.code.gson:gson`。

## 2. 应用清单模块（Manifest）
- 作用：声明应用组件、系统权限、入口 Activity 与服务。
- 实现方法：
  - 文件：`app/src/main/AndroidManifest.xml`
  - 权限声明：
    - `SYSTEM_ALERT_WINDOW`（悬浮窗）
    - `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（忽略电池优化请求）
    - `INTERNET`（NTP 校时）
    - 存储权限（新旧兼容声明）：`READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` / `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` / `READ_MEDIA_AUDIO`
  - 组件声明：
    - `MainActivity`
    - `AutoClickAccessibilityService`
    - `FloatingWindowService`
    - `TimerFloatingWindowService`

## 3. 导航壳模块（MainActivity）
- 作用：提供主导航壳与应用启动入口。
- 实现方法：
  - 文件：`app/src/main/java/com/example/littleclicker/MainActivity.kt`
  - 两个 Tab：`自动点击`、`关于`。
  - 默认首页：`自动点击`。
  - 在入口处初始化 `AutoClickCoordinator`，供页面和服务共享状态。
  - 系统栏沉浸：三个 Activity 均在 `onCreate` 调用 `enableEdgeToEdge()`，状态栏透明，图标在浅色模式为黑色、深色模式为白色；`values` / `values-night` 主题同步设置 `windowLightStatusBar`，覆盖启动窗口阶段。新增 Activity 时需同样处理。
  - 启动时运行时权限：用户确认协议后首次触发存储权限请求（按 Android 版本分支请求新旧权限），并通过幂等调度避免窗口焦点回调重复申请。

## 3.1 首次使用用户协议模块（UserAgreementGate + UserAgreementStore）
- 作用：首次进入应用时展示用户协议，并在确认后永久记录当前协议版本的接受状态。
- 实现方法：
  - 使用 miuix `WindowDialog`，不依赖页面 `Scaffold`，可覆盖主页面、动作管理和外部配置导入入口。
  - 协议正文使用可滚动容器，从 `res/raw/user_agreement.txt` 以 UTF-8 完整读取，直接兼容 TXT 中的 LF/CRLF 真实换行；当前为占位文案。
  - 左侧“取消”及返回键退出应用；点击黑色遮罩只拦截操作，不关闭弹窗或应用；右侧强调色“确认”按钮等待 `5s` 后才启用。
  - 接受标记位于 `filesDir/user_agreement_accepted_v1.marker`，仅以版本化文件是否存在判断；清除应用数据或升级标记版本后会重新弹出。
  - 配置初始化、NTP、更新和公告联网保持原启动时机，仅系统媒体权限申请延后至协议确认后。

## 4. 自动点击页面模块（AutoClickScreen）
- 作用：提供自动点击配置、定时、运行控制与权限引导。
- 实现方法：
  - 文件：`app/src/main/java/com/example/littleclicker/ui/AutoClickScreen.kt`
  - 保留 3 项权限卡片：悬浮窗、无障碍、电池优化。
  - 深色适配：页面背景渐变、卡片容器、成功态/强调色、定时大时钟区域均支持深浅模式动态配色。
  - 配置项：
    - `profile.name`
    - `cycleCount`（运行方式为 `运行一次` 时的整套脚本运行次数，默认 `1`）
    - `runMode`（`运行一次` / `循环运行直至手动停止`）
    - `loopIntervalDelayMs`（循环模式下每轮结束后的等待时长，默认 `200ms`）
    - `recordingMode`（`仅录制` / `录制时穿透到应用`）
    - 每个点击点的 `delayMs`、`touchDurationMs`、`repeatCount`
  - 定时项：
    - 自定义 `hh:mm:ss` 选择器（默认当前时分，秒默认 `00`）
    - 提前执行毫秒配置 `scheduleAdvanceMs`（默认 `0ms`，修改后立即自动保存）
    - 大字实时时钟显示 `HH:mm:ss.S`（1 位小数）
    - NTP 状态展示、NTP 服务器配置入口
    - 选择时间与 NTP 配置弹窗位于 `ui/TimerDialogs.kt`，使用 miuix `WindowDialog` + `NumberPicker` / `TextField`
    - 定时悬浮窗开关入口（设置时间成功后会自动尝试开启）
    - 设定时间规则展示与过期提示
  - 运行项：开启悬浮窗、立即开始、暂停/继续、停止、保存配置。
  - 悬浮窗启动闸门：动作悬浮窗与定时悬浮窗启动前统一检查 `悬浮窗/无障碍/电池优化` 三项权限，缺失时自动跳转对应设置页并提示，阻止启动。
  - 动作列表：支持 `点击/滑动/Home/Back/多任务` 添加、编辑、删除与上下调整顺序；编辑弹窗与动作悬浮窗共用 `ui/ActionDialogs.kt`，通过 `AutoClickCoordinator.updatePoint` 更新，删除调用 `removePoint`，顺序调整调用 `movePointOrder` 并立即自动保存。
  - 软件提示：由 `HitokotoClient` 在 IO 协程异步请求 `https://international.v1.hitokoto.cn/`，按 `hitokoto---from` 展示；加载和失败状态有独立文案，刷新失败保留当前已获取句子。
  - 页面底部“全局配置”：Miuix `SuperSwitch` 控制“重启后清除定时点击设置”，应用进程重启时生效，页面重建不会清除定时。

## 5. 自动点击数据模块（Models + Repository）
- 作用：定义自动点击数据结构并提供本地 JSON 持久化。
- 实现方法：
  - 文件：
    - `app/src/main/java/com/example/littleclicker/autoclick/AutoClickModels.kt`
    - `app/src/main/java/com/example/littleclicker/autoclick/AutoClickRepository.kt`
  - 核心模型：
    - `AutoClickPoint`
      - 动作类型：`Click` / `Swipe` / `Home` / `Back` / `Recents`
      - 仅 `Click` / `Swipe` 使用屏幕坐标
      - 滑动动作支持终点坐标：`endX` / `endY`
    - `AutoClickProfile`
      - 新增 `ntpServerHost`（默认 `ntp.aliyun.com`）
      - 新增 `scheduleAdvanceMs`（保存“提前多少毫秒执行”，默认 `0`）
      - 新增 `scheduleRuleHms`（保存 `hh:mm:ss` 规则）
    - `AutoClickRunState`
    - `TimeSyncState`
  - 存储位置：`filesDir` 私有目录（`autoclick/profiles/*.json`、`autoclick/state.json`）。
  - 兼容策略：旧 JSON 缺失新增字段时自动回填默认值，不破坏历史配置。
  - 定时字段随本地配置持久化；应用首次初始化时，根据全局偏好决定先清除所有配置的定时或恢复当前配置未过期的定时。取消时立即保存清除后的执行时间；到点触发先清除内存中的待执行时间，并异步保存，避免磁盘写入拖慢点击。导入、复制及另存的新配置不继承待执行定时。

## 6. 自动点击协调模块（AutoClickCoordinator）
  - 作用：统一页面、悬浮窗、无障碍服务的状态与操作入口。
- 实现方法：
  - 文件：`app/src/main/java/com/example/littleclicker/autoclick/AutoClickCoordinator.kt`
  - 能力：
    - 管理 `profile/profiles/runtime/recording` 的 `StateFlow`
    - 管理 `timeSync`（NTP 校时状态）`StateFlow`
    - 点击点增删拖拽、顺序调整与参数更新
    - `scheduleAtHms(hour, minute, second)` 定时规则配置与触发（实际执行时间 = 设定整秒时间 - `scheduleAdvanceMs`）
    - 轮询对齐时钟触发（20~50ms 级轮询）
    - 定时触发执行时使用“当前配置快照”的运行方式（运行一次按 `cycleCount` 重复整套脚本 / 循环运行）
    - NTP 校时（`syncNtpTime` / `updateNtpServer` / `currentAlignedNowMillis`）
    - 每个定时任务使用独立 `ScheduleTimeSyncGate`，在实际执行时间（含提前毫秒）前 60 秒异步强制校时一次；不足 60 秒立即执行，校时后的时钟回拨不会重复请求。取消、替换任务后旧轮询停止。
    - 启动/暂停/继续/停止执行
    - 自动点击配置保存、加载、删除与列表刷新

## 7. 无障碍执行模块（AutoClickAccessibilityService）
- 作用：执行自动点击手势队列，并支持并发保护与暂停/继续/停止。
- 实现方法：
  - 文件：`app/src/main/java/com/example/littleclicker/service/AutoClickAccessibilityService.kt`
  - 执行方式：`dispatchGesture`（点击/滑动）+ `performGlobalAction`（Home/Back/多任务）。
  - 录制回放：提供“单动作回放”入口，供录制流程在每次记录后立即模拟刚录制动作。
  - 队列规则：按点位顺序、每点重复、全局循环展开执行。
  - 运行中热键：支持按下“音量下键”强制停止当前自动点击任务。
  - 运行态提示：自动点击运行期间在屏幕底部展示透明红色提示文案（`按音量下键可强制停止`），提示层为不可触摸悬浮层，不影响底层点击。
  - 生命周期：服务连接后注册实例；销毁时释放任务与协程。

## 8. 自动点击悬浮窗模块（FloatingWindowService）
- 作用：提供自动点击专用可拖拽悬浮面板与点位拖拽能力。
- 实现方法：
  - 文件：`app/src/main/java/com/example/littleclicker/service/FloatingWindowService.kt`
  - 渲染：`WindowManager + ComposeView`。
  - 面板按钮顺序：运行、录制/停止录制、添加动作、删除最新动作、关闭（X）。
- 录制能力：录制开启后采集屏幕点击并转为动作，停止录制后保留结果。
  - 录制联动：每次成功录制一个动作后，自动模拟执行该动作，便于用户继续录制下一步。
  - 滑动联动延迟：录制到滑动动作后，自动模拟前先等待 `200ms`，降低系统与悬浮层状态切换导致的短滑动回放失败。
  - 时长策略：录制滑动时按真实手势时长记录，并设置最小时长下限，提升滑动回放稳定性。
  - 短滑动策略：对“快速短滑动”增加判定分支，避免被误识别为点击。
  - 穿透机制：录制回放窗口内临时将录制层设为不可触摸，使模拟动作透传到底层应用。
  - 防重复录制：自动模拟执行期间启用短暂输入忽略窗口，避免把模拟动作再次录进动作列表。
  - 覆盖层策略：录制态下新建点位覆盖层默认不可触摸，降低回放时路径被新点位短暂遮挡的概率。
  - 非坐标动作策略：`Home` / `Back` / `多任务` 不渲染屏幕点位气泡，仅在动作列表中展示与编辑。
  - 越界点位策略：切换横竖屏时不再自动把坐标纠正回当前屏幕范围；允许保留并保存超出当前屏幕可视区的动作坐标。
  - 动作展示：面板列表与画圈标签统一显示 `序号.动作类型`（如 `1.点击`、`2.滑动`）。
  - 动作编辑：列表内支持铅笔图标编辑、垃圾桶图标删除。
  - 编辑防遮挡：长按进入“编辑动作”时，临时将动作悬浮层完全隐藏（透明度 `0`）且不可触摸；编辑框关闭后自动恢复。
  - 保存策略：`AutoClickCoordinator` 后台每 `1000ms` 自动保存当前配置；关闭悬浮窗前会再执行一次即时保存，减少最后 1 秒窗口内变更丢失。
- 关闭策略：关闭悬浮窗（含面板关闭按钮与主页面开关关闭）前先保存当前配置，再停止服务；不再执行“关闭即回滚未保存改动”。
  - 主题策略：主面板与点位气泡跟随系统深浅模式切换（Material3 `darkColorScheme/lightColorScheme` + 主题化颜色）。
  - 尺寸策略：主面板内布局按 `FLOATING_PANEL_SCALE_FACTOR = 0.5` 缩放（按钮、列表、间距、圆角统一缩放）。
  - 拖动能力：面板拖动与点位拖动均支持边界约束，避免移动到屏幕外。
  - 点位编辑：支持悬浮窗长按点位编辑，也支持主页点击点列表进入编辑弹窗（坐标/延迟/触摸时长/重复次数）。
  - 点位：支持多点拖拽、删除，顺序按添加顺序稳定显示。
  - 对外入口：`startAutoClickOverlay(context)` / `stopAutoClickOverlay(context)`。

## 9. 配置管理模块（ConfigManageActivity + ConfigManageScreen）
- 作用：管理自动点击配置（保存、另存、加载、删除）。
- 实现方法：
  - 文件：
    - `app/src/main/java/com/example/littleclicker/ConfigManageActivity.kt`
    - `app/src/main/java/com/example/littleclicker/ui/ConfigManageScreen.kt`
  - 支持：
    - 编辑当前配置名称与循环次数
    - 保存当前配置/另存为新配置
    - 复制现有配置（自动命名为 `原配置名_副本`）
    - 本地配置列表加载与删除
  - 顶栏：使用 `miuix TopAppBar`（左上角返回导航图标），由 `Scaffold` 统一承载。
  - 深色适配：页面背景、卡片底色、激活态高亮与状态文字颜色随系统深浅模式自动切换。

## 10. 关于模块（AboutScreen）
- 作用：展示应用品牌信息和占位入口。
- 实现方法：
  - 文件：`app/src/main/java/com/example/littleclicker/ui/AboutScreen.kt`
  - 展示图标（`drawable/icon`）、名称、版本。
  - 保持原有列表样式，并在列表项中接入外链：
    - 官网：`https://littlecold.cn/`
    - QQ群加群链接：`https://qm.qq.com/q/vTyFd6Fsti`

## 11. UI 通用工具模块（UiHelpers）
- 作用：集中权限跳转、状态检测、日期时间选择与格式化。
- 实现方法：
  - 文件：`app/src/main/java/com/example/littleclicker/ui/UiHelpers.kt`
  - 关键格式化：
    - `formatDateTime`
    - `formatHms`
    - `formatHmsWithTenths`
  - 启动前置检查：
    - `ensureOverlayStartPermissions`

## 14. 动作参数自动保存规则
- 作用：在“编辑动作参数”后立即持久化，避免用户忘记手动保存。
- 实现方法：
  - 悬浮窗参数编辑（`FloatingWindowService.showPointEditDialog`）保存动作参数后自动调用 `AutoClickCoordinator.saveProfile()`。
  - 首页点击点编辑（`AutoClickScreen.showPointEditDialog`）保存动作参数后自动调用 `AutoClickCoordinator.saveProfile()`。

## 12. NTP 校时模块（SntpClient）
- 作用：通过 UDP 123 发起 SNTP 请求，计算时钟偏移和往返延迟。
- 实现方法：
  - 文件：`app/src/main/java/com/example/littleclicker/autoclick/SntpClient.kt`
  - 输出：`offsetMillis`、`delayMillis`、`serverHost`。
  - 失败兜底：同一服务器已经成功校时后，刷新失败保留上次偏移；从未成功校时则回退到本机时间。校时不阻塞定时轮询，协程取消不作为网络失败处理。

## 16. 全局偏好模块（GlobalPreferences）
- `global_preferences.xml` 独立保存 `clear_schedule_on_restart`，默认 `true`，延续原有启动清除行为。
- 偏好通过 `StateFlow` 供 UI 订阅，修改后立即持久化，不随点击配置导入、复制或切换。
- 初始化顺序：加载偏好和当前配置 → 按需清除所有配置的定时 → 恢复定时 → 启动自动保存，避免先恢复后清除造成抢先触发。

## 13. 定时悬浮窗模块（TimerFloatingWindowService）
- 作用：提供独立于动作编辑悬浮窗的定时状态浮窗。
- 实现方法：
  - 文件：`app/src/main/java/com/example/littleclicker/service/TimerFloatingWindowService.kt`
  - 渲染：`WindowManager + ComposeView`。
  - 样式：灰色半透明背景、圆角、可拖动；背景宽度随文字内容和字体大小自适应（最大 680dp）。
  - 字体设置：在首页“定时”卡片通过 Miuix `Slider` 调整 12–32sp；字号变大时字重同步提升。
  - 持久化：展示偏好独立存储在 `SharedPreferences` 文件 `timer_floating_window_preferences.xml`，不包含在点击配置中。
  - 文案：未开启无障碍时仅显示 `HH:mm:ss.S`；开启无障碍后额外显示 `设定时间`、`运行状态`。
  - 主题：跟随系统深浅模式选择 Miuix 色板，保留灰色半透明视觉风格并提升边框可读性。
  - 对外入口：`start(context)` / `stop(context)` 与 `overlayVisible` 状态流；启动仅要求悬浮窗权限。

## 15. 应用更新与公告检查模块（AppUpdateChecker / AppNoticeChecker + AutoClickScreen 顶部 Banner）
- 作用：应用启动时检查线上版本与公告 Banner，并在首页顶部提示可点击入口。
- 实现方法：
  - 文件：
    - `app/src/main/java/com/example/littleclicker/update/AppUpdateChecker.kt`
    - `app/src/main/java/com/example/littleclicker/update/AppNoticeChecker.kt`
    - `app/src/main/java/com/example/littleclicker/MainActivity.kt`
    - `app/src/main/java/com/example/littleclicker/ui/AutoClickScreen.kt`
  - 检查地址：
    - 更新：`https://littlecold.cn/littleclicker/version.txt`
    - 公告 Banner 配置：`https://littlecold.cn/littleclicker/banner/config.txt`
  - 解析规则：按 `|` 分割三段（`版本号|下载链接|更新日志`）。
  - 公告规则：按 `|` 分割两段（`图片地址|跳转地址`）。
  - 公告缓存：
    - 启动时先读取本地缓存配置与图片，再异步请求云端公告刷新界面；
    - 云端请求成功后自动回写 `filesDir/banner/config_cache.txt` 与 `filesDir/banner/banner_cache.*`；
    - 若云端成功返回空公告或非法公告，则清理本地缓存，避免陈旧公告长期残留；
    - 若云端配置可用但图片下载失败，则保留当前本地缓存，不用空状态覆盖首页。
  - 比对规则：线上 `versionCode` 大于本地 `BuildConfig.VERSION_CODE` 时判定为有更新。
  - 展示规则：
    - 有公告时显示 2:1 Banner，圆角 8dp，支持自动横向滚动播放；
    - 有更新时显示“检测到更新！点击下载”卡片，副文案为更新日志。
  - 交互：点击卡片后通过系统浏览器打开下载链接。
