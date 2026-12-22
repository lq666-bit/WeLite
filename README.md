# WeLite

轻量级微信 LSPosed 增强模块，参考 [Ujhhgtg/WeKit](https://github.com/Ujhhgtg/WeKit) 的架构与 DexKit 动态特征匹配实现，体积精简（约 1.9 MB），支持自动适配混淆类名/方法并缓存结果。

## 功能

| 功能 | 说明 | 默认状态 |
| --- | --- | --- |
| **移除小程序开屏广告** | 作用于主进程与 `:appbrand*` 进程，拦截 `AppBrandAdUI` 及开屏广告加载逻辑（将 `JsApiShowSplashAd` 的 `show` 置为 `false` 正常收起加载页不卡死） | 开启 |
| **跳过小程序加载页（实验性）** | 拦截 `AppBrandRuntime.showSplash`，隐藏小程序启动 Loading 页 | 关闭 |
| **拦截朋友圈广告** | 阻断 `com.tencent.mm.plugin.sns.storage.ADInfo(String)` 构造函数 | 开启 |
| **消息防撤回** | 拦截对方/跨端撤回（`XmlParser` `revokemsg`）及本机自己撤回（`NetSceneRevokeMsg` `onGYNetEnd` + 补发 `IOnSceneEnd` 防转圈） | 开启（本机撤回默认关闭） |
| **标记已撤回消息** | 被拦截的消息气泡半透明并在外侧显示适配深/浅色模式的「**已撤回**」胶囊角标，即时刷新并持久化记录（`welite_recalled.txt`，保留最近 2000 条） | 开启 |
| **防撤回 Toast 提示** | 拦截撤回事件时在屏幕底部弹出简短提示 | 开启 |
| **嵌入微信设置入口** | 同时兼容新版 `setting_new`（8.0.69+，通过 `DexMaker` `ProxyBuilder` 动态注入 `SettingGroupMain`）与旧版 `SettingsUI`（`IconPreference`），点击弹出原生深/浅色开关对话框 | — |

## 已验证环境

- **微信版本**：`8.0.81 (3240)`
- **框架**：LSPosed（`xposedminversion = 93`）

## 安装与使用

1. 前往 [Releases](../../releases) 下载安装最新的 `WeLite-v1.0.2.apk`。
2. 在 **LSPosed** 中启用 **WeLite**，作用域勾选 **微信（`com.tencent.mm`）**。
3. 强行停止并重新打开微信（首次启动会通过 DexKit 自动扫描特征并按 `versionCode + lastUpdateTime` 缓存，后续启动秒开）。
4. 进入 **微信 →「我」→「设置」→「WeLite 模块设置」** 自由开关各项功能。
   - 开关即时写入微信私有目录 `welite_config.properties`，主进程与 `:appbrand*` 进程间实时共享。
   - 小程序开屏广告开关对新打开的小程序生效。

## 从源码编译

本地编译环境需要：`aapt`、`javac`（JDK 11+）、`zipalign`、`apksigner`、`zip`/`unzip`、`curl`。

```bash
# 1. 下载 DexKit / DexMaker 等运行依赖
chmod +x fetch_deps.sh build.sh
./fetch_deps.sh

# 2. 将以下编译依赖放入 libs/ 目录：
#    - android.jar（Android SDK 平台 jar）
#    - api-82.jar（Xposed Bridge API 82）
#    - r8.jar（含 D8 工具）

# 3. 编译并签名（首次运行会自动生成本地 debug.keystore）
./build.sh
```

## 致谢与许可

- 核心 Hook 特征与 `setting_new` 注入思路参考自 [Ujhhgtg/WeKit](https://github.com/Ujhhgtg/WeKit)（GPL-3.0）。
- 运行时 DEX 特征检索依赖 [LuckyPray/DexKit](https://github.com/LuckyPray/DexKit)。
- 动态子类代理依赖 [linkedin/dexmaker](https://github.com/linkedin/dexmaker)。
- 本项目以 **GPL-3.0** 协议开源，详见 [LICENSE](LICENSE)。

## 免责声明

仅供学习与技术研究交流使用。微信用户协议禁止使用第三方 Hook 插件，使用可能存在账号风控风险，请自行评估并承担责任。
