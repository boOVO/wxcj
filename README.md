# WeChat Anti-Recall（8.0.80 精简版）

只做一件事：微信 **8.0.80（versionCode 3202）** 里，别人撤回消息时保留原消息，并插入一条
“xxx 尝试撤回一条消息”的原生系统提示。基于 LSPosed / libxposed Modern API 102。

## 功能

- 他人撤回消息时保留原消息，并插入原生文字系统提示（type 10000）。
- 自己的消息撤回仍走微信原生流程，可重新编辑。
- 只在微信主进程、只在这个版本上装 Hook；版本不匹配时什么都不做。
- 不联网、无常驻服务、无后台轮询。

不含：提示可点击定位、其他微信版本适配、桌面快捷方式开关。

## 兼容性

| 项目 | 要求 |
| --- | --- |
| 目标应用 | 微信 8.0.80（3202），其他版本不生效 |
| Android | 8.1（API 27）及以上 |
| 框架 | 支持 libxposed Modern API 102 的 LSPosed |
| 模块版本 | 1.7.0（versionCode 19） |

## 数据说明

模块使用微信自身的消息记录和 UI 组件，不读取或上传聊天内容。插入的提示就是一条普通的
微信系统消息，保存在微信本地数据库里。

## 安装

1. 构建或安装 APK。
2. LSPosed 里启用模块，作用域只勾“微信”。
3. 强制停止微信后重新打开。

回滚：LSPosed 里停用模块并重启微信，或直接卸载。

## 构建

需要 JDK 17、Android SDK 36，并能从 Maven Central 取到 `io.github.libxposed:api:102.0.0`。

```powershell
.\gradlew.bat clean :app:assembleDebug
```

产物在 `app/build/outputs/apk/debug/`。

## 许可证

原始项目为 MIT License（Copyright (c) 2026 yylsping），修改部分沿用同一许可。

## 免责声明

仅供学习、研究和个人设备使用，与腾讯、微信、LSPosed 均无隶属关系。使用前请自行确认
符合当地法律和微信服务条款。
