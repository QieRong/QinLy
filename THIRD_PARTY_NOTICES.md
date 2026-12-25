# 第三方开源组件与资产许可说明（Third-Party Notices）

青律（Qinly）源码采用 MIT License（见根目录 `LICENSE`）。本应用在构建与运行中引用了以下第三方开源组件与数据资产，各自遵循其原始许可协议：

| 组件 / 资产 | 版本 / 来源 | 许可协议 | 用途说明 |
| --- | --- | --- | --- |
| [AndroidX / Jetpack Compose / Material 3](https://developer.android.com/jetpack) | Compose BOM 2026.03.01（Compose 1.10.6 / Material 3 1.4.0）· Core KTX 1.13.1 · Activity 1.9.3 · Lifecycle 2.8.7 | Apache License 2.0 | Android 界面框架、主题与生命周期 |
| [AndroidX Media3](https://github.com/androidx/media) | 1.10.2（ExoPlayer / Common / Session） | Apache License 2.0 | 本地与在线音频播放及系统媒体会话 |
| [Kotlin Standard Library & Coroutines](https://github.com/JetBrains/kotlin) | Kotlin 2.0.21 | Apache License 2.0 | 编程语言与异步协程运行时 |
| [Lucide Icons](https://lucide.dev) | ISC | ISC License | 全应用矢量线性图标（`ui/icons/LucideIcons.kt`） |
| [OpenCC](https://github.com/BYVoid/OpenCC/tree/ver.1.1.9) | 1.1.9 词典（`TSCharacters.txt`、`TSPhrases.txt`） | Apache License 2.0 | 歌词繁简显示转换，原始许可文本随包内置于 `app/app/src/main/assets/opencc/LICENSE` |
| [JUnit 4](https://junit.org/junit4/) | 4.13.2（仅测试依赖，不打入安装包） | Eclipse Public License 1.0 | JVM 单元测试框架 |

## 外部公开服务与自定义数据源声明

- 联网歌词支持开放社区服务 [LRCLIB](https://lrclib.net)，自动封面元数据补全支持官方公开 iTunes Search API（二者均可在应用设置中随时关闭或清除缓存）。
- 独立「开放扩展音源」分组仅提供默认关闭的官方公开免密钥 API 示例（Audius / ccMixter），未显式开启前不发起任何请求。
- 本开源仓库不包含任何商业音乐平台接口、私有抓包逻辑或第三方预置解析脚本。用户如需接入自有或合法授权的数据服务，可通过 [青律音源配置 v1](docs/specs/qinly-source-v1.md) 或兼容扩展脚本协议自行导入，并自行承担对应服务的合规与版权责任。
