# 酷狗SE (`mynorant.kg.se`)

基于 **libxposed API 102** 的现代 Xposed 模块，针对酷狗音乐（`com.kugou.android`）提供多层抗混淆开屏广告拦截与宿主内布局探测精简功能。

- 仓库地址：<https://github.com/Mynorant/kg.se>
- 开源协议：[MIT License](LICENSE)

---

## 功能特性

### 1. 多层抗混淆开屏拦截
基于方法签名与关键路径匹配，减少酷狗小版本更新带来的失效风险：
- **去除冷启动开屏**：注入 `ArkSplashAdFetcher` 跳过标识并拦截 `SplashManager` 判定。
- **去除热启动开屏**：拦截 `TMEAds` 开屏频控 / 广告位判断及 `ForeSplashFetcher` 拉取流程。
- **阻断广告预拉取**：拦截 `ForeSplashRequester` 后台预加载请求。
- **拦截开屏页兜底**：拦截 `Instrumentation.execStartActivity` 中拉起热启动开屏页的 `Intent`，并对 `ForeNoBgSplashActivity` 执行初始化后无动画即时关闭。

### 2. 布局探测与控件持久化隐藏
在宿主进程内直接注入纯 Android 原生 SDK 构建的可拖动、可缩放、可折叠悬浮窗口（适配系统莫奈动态取色与深浅色切换）：
- **穿透拾取模式**：自底向上 / 逆绘制序命中测试，自动穿透酷狗主界面顶层透明占位容器与全屏空布局，点击宿主控件即高亮并在布局树中展开定位。
- **视口跟随刷新**：在“拾取”模式下滑动宿主界面，自动定位当前可视滚动容器并同步布局树视口。
- **优先级视觉标注**：优先展示控件加载出的文本、摘要及 `20dp` 图标缩略图，其次显示资源名或类名路径。
- **持久化规则隐藏**：按 `Activity`、资源条目名（`resEntryName`）、ID 路径、结构路径及文本锚点生成非数字 ID 指纹，重启宿主后依然生效；清空规则支持二次确认。
- **规则导入 / 导出**：支持在模块面板通过系统文件选择器导出 / 合并导入 JSON 隐藏规则，并在酷狗运行中实时同步或于冷启动时经远程文件自动同步。

### 3. 拦截日志与配置面板
- **纯原生紧凑配置面板**：`SettingsActivity` 与悬浮窗均严格基于原生 SDK 控件动态构建，无第三方 UI 库依赖。
- **双端日志管理**：开启“输出拦截日志”后，日志同步写入框架日志与宿主私有目录 `/data/data/com.kugou.android/files/kg_se_intercept.log`（自动滚动上限 256 KB），支持在模块面板一键清空或导出日志文件。

---

## 环境要求

| 项目 | 要求 / 说明 |
| --- | --- |
| Xposed 框架 | 支持 `libxposed API 102` 的 Xposed 框架（如 LSPosed 分支 Vector 等） |
| 目标应用 | 酷狗音乐（`com.kugou.android`，基于 `20.7.3` 分析适配） |
| 模块作用域 | 静态作用域已声明 `com.kugou.android` |
| 编译配置 | `compileSdk = 37` / `minSdk = 37` / `targetSdk = 37` / Java 17 |

---

## 使用说明

1. 安装 `酷狗SE` 并在 Xposed 管理器中启用模块，确认作用域已勾选 **酷狗音乐（`com.kugou.android`）**。
2. 打开 `酷狗SE` 配置面板，按需开启“开屏拦截”、“布局精简”或“输出拦截日志”。
3. 若开启“开启布局探测”，进入酷狗音乐后顶层将出现可拖动悬浮窗：
   - **拾取 / 操作** 芯片用于切换“点选控件定位”与“正常操作宿主”。
   - **布局 / 已隐** 芯片用于切换实时布局树与已持久化隐藏的规则列表。
   - **收起** 芯片可将浮窗折叠为可拖动的迷你胶囊。

---

## 从源码构建

1. 克隆仓库并在项目根目录复制签名配置模板：
   ```bash
   cp keystore.properties.example keystore.properties
   ```
2. 按需编辑 `keystore.properties`，填入本地密钥库路径、别名与密码（该文件与 `*.jks` / `*.keystore` 已列入 `.gitignore`，不会被提交）。
3. 执行 Release 构建：
   - Windows：
     ```powershell
     .\gradlew.bat assembleRelease
     ```
   - Linux / macOS：
     ```bash
     ./gradlew assembleRelease
     ```
   构建产物位于 `app/build/outputs/apk/release/`。

---

## 目录结构

```text
app/src/main/
├── java/mynorant/kg/se/
│   ├── ConfigKeys.java                     # 配置键值、进程间桥接协议与运行配置快照
│   ├── KgSeApp.java                        # 模块 Application 入口与 XposedService 绑定
│   ├── XposedBridgeState.java              # 远程首选项与远程文件读写桥接
│   ├── ui/                                 # 纯原生莫奈极客配置界面
│   └── xposed/
│       ├── KgSeModule.java                 # API 102 模块入口与热重载挂钩管理
│       ├── SplashAdBlocker.java            # 多层抗混淆开屏拦截实现
│       ├── InterceptLogStore.java          # 宿主侧滚动拦截日志存储
│       └── layout/                         # 布局扫描、穿透拾取、悬浮窗与规则持久化
└── resources/META-INF/xposed/
    ├── module.prop                         # API 102 模块声明
    ├── java_init.list                      # 模块入口类声明
    └── scope.list                          # 静态作用域列表
```

---

## 协作者与致谢

- **[半城雨岁辞 (Mynorant)](https://github.com/Mynorant)**：项目发起与方向设计、真机测试、分析工具与签名环境提供。
- **Gemini (Google Antigravity)**：核心实现与协同开发（逆向分析、抗混淆拦截、原生莫奈 UI、悬浮布局探测及调试修复）。
- **开源生态**：感谢 [libxposed](https://github.com/libxposed) 与 LSPosed / Vector 提供的现代 Xposed API 支持。

