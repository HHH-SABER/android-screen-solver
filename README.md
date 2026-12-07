# 安卓识屏答题（Android Screen Solver）

安卓端屏幕识别 + 多模态大模型自动解题工具。基于 [HanakoAI](https://github.com/zyf2007/HanakoAI) 二次开发，使用 DeepSeek 多模态模型识别屏幕上的题目并给出答案，通过悬浮球展示。

> **用途声明**：本项目仅供个人学习与技术研究，严禁用于任何考试、测评、招聘笔试的作弊、代考或实时答题辅助。使用者的一切行为及后果由其本人承担，与作者无关；作者未授权任何第三方以本项目名义提供代考、代答或收费服务。详见 [使用条款与免责声明](使用条款.md)。


## 功能

- **视觉解题**：截屏后调用 `deepseek-flash` 多模态接口，支持图形推理等非纯文字题。
- **连续跟题（AUTO 模式）**：长按「启动」进入自动模式，画面变化（亮度网格 diff ≥ 0.015）并稳定 900ms 后自动抓帧识别，无需手动点悬浮球。
- **多题同屏**：一屏多题时一次返回全部答案，格式如 `46.C 47.B 48.A`。
- **题号累积**：悬浮球按真实题号显示（单题 `46.C`，多题 `46.C 47.B`），滚动换页后按题号合并。
- **缺题补全**：题目被截断时模型只返回 `47?`，滚动后由已知字母补全，不猜答案。
- **思考模式开关**：设置页可切换 DeepSeek 思考模式（更准但更慢）。
- **悬浮球菜单**：单击识别一次，双击打开中文快捷菜单（视觉 / 联网 / 连题 / 设置），胶囊宽度随文字自适应。
- **评测台**：`模拟考试/` 内自带 107 题模拟考试页、三题同屏页与图形推理页，用于本机验证。

## 来源与许可证

本仓库包含以下上游项目的衍生代码：

| 上游 | 版本 / 提交 | 许可证 |
| --- | --- | --- |
| [zyf2007/HanakoAI](https://github.com/zyf2007/HanakoAI) | v0.0.19-alpha (`a914428`) | AGPL-3.0 |
| [ciddwd/overlay-translator](https://github.com/ciddwd/overlay-translator) | `64a7aa2` | Apache-2.0 |

由于包含 HanakoAI 的衍生代码，**本仓库整体按 GNU AGPL-3.0 发布**，完整协议见根目录 `LICENSE`（与 `HanakoAI/LICENSE` 一致）。上游版权归其原作者所有；`overlay-translator/` 目录下保留其 Apache-2.0 许可证与声明。

任何人在修改、分发或通过网络使用本项目时，需同样遵守 AGPL-3.0：保留版权与许可声明、标注修改、并提供完整源码。

## 相对上游的主要修改

- 新增 DeepSeek（OpenAI 兼容）提供方：`thinking` 开关、服务端 `deepseek_web_search` 与客户端工具的组合规则（修复关闭思考时同时下发工具导致的 HTTP 400）。
- 新增连续跟题控制器：AUTO 模式自动开启、画面变化触发、录屏会话延迟重试、画面稳定判定。
- 多题答案解析与题号规范化（`1.A`、`1、A`、`46.C` 等），`?` 占位与跨帧合并，换套题自动清空。
- 悬浮球显示改为自适应胶囊，新增中文快捷菜单，AUTO 下长按改为弹菜单。
- 设置页新增「思考模式」开关；`AppSettings` 增加 `thinkingModeEnabled`。
- 新增 `模拟考试/` 本地评测页面与脚本。

## 目录结构

```
HanakoAI/            # 主 App（Android，Kotlin + Compose）
overlay-translator/  # 上游参考实现（悬浮翻译/OCR）
模拟考试/             # 本地题库服务与测试页面
gradle-mirror.init.gradle
```

## 构建

环境：JDK 17、Android SDK（platform 34/35/36）、Gradle 8.13。

```bash
cd HanakoAI
./gradlew.bat :app:assembleLiteDebug -PhanakoShowDebugLogs=true
```

产物：`HanakoAI/app/build/outputs/apk/lite/debug/app-lite-arm64-v8a-debug.apk`

国内网络可在项目根目录使用 `gradle-mirror.init.gradle`（`-I ../gradle-mirror.init.gradle`）。

## 安全说明

本仓库**不包含**任何 API Key、账号配置、`local.properties`、构建产物与安装包。首次运行需在 App 设置中自行填写模型服务地址与 Key。

`模拟考试/questions.json`、答题截图与 `_backup/` 配置备份未纳入版本库（版权与密钥原因）。

## 使用条款

本项目整体以 AGPL-3.0 发布；名称与商标不随代码授权，严禁用于考试作弊等违规场景。因他人下载、修改、转发或滥用本项目产生的一切后果，由行为人自行承担，作者不承担任何责任。完整条款见 [使用条款与免责声明](使用条款.md)。
