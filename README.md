# 方格数独

原创中文 Android 数独应用。应用包名为 `com.gridnote.sudoku`，最低支持 Android 8.0。棋盘、原创题库、提示和历史记录都在本机使用，无需网络权限。

| 玩法 | 题库 |
| --- | --- |
| 经典数独 | 100 道 9×9 题，五档难度 |
| 休闲模式 | 30 道 6×6 题，使用 2×3 宫 |
| 特殊图形 | 60 道 9×9 题，初始数字按三种对称模式分布 |
| 杀手数独 | 60 道 9×9 题，三档难度，笼内数字互异且满足目标和 |
| 每日挑战 | 366 道独立题，按设备本地日期依序选题，周期固定为 366 天 |

每种普通玩法独立保留一局。每日挑战按日期保存，日历最早开放到 2026 年 1 月 1 日。完成一局后，统计会记录成绩，暂停和离开棋盘时停止计时。提示先展示推理和相关格子，需要时可选择填入或揭晓答案。

点开未完成的对局，弹窗会显示玩法、难度、用时和已填格数。可以继续原局，或在确认后结束原局并开新局。普通玩法会换题。每日挑战重开后仍是当天的题目。

应用内弹窗使用同一套卡片样式。「设置 → 外观」可选择跟随系统、浅色或深色，默认跟随系统，并会记住手动选择。

逐格反馈开启时，填对的格子显示勾号，之后只能用「撤销」回退该步。关闭反馈会暂停计错，未确认的数字可反复修改。游戏音效可在设置里单独开关。

选中题面数字或已确认格时，轻点数字键可跳到棋盘上已显示的同号格。查找按从左到右、从上到下的顺序进行，到末尾后从开头查找。选中可编辑格时，数字键用于填数或记笔记。

## 构建与安装

需要 JDK 17 或 21、Android SDK Platform 36、Build Tools 36.0.0，以及生成和校验题库所需的 Python 3.10+。用 `JAVA_HOME` 指定 JDK，用 `ANDROID_HOME` 或 Android Studio 生成的 `local.properties` 指定 SDK。签名脚本默认查找 `ANDROID_HOME`，也可用 `-Sdk` 指定。

```powershell
py -B tools\generate_catalog.py --verify
.\gradlew.bat :app:testDebugUnitTest :app:lintRelease
powershell -ExecutionPolicy Bypass -File .\tools\build_release.ps1 -Sdk $env:ANDROID_HOME
adb install -r .\dist\GridSudoku-1.0.5.apk
```

首次签名会在本机 `.tooling/signing` 创建独立密钥，并用 Windows DPAPI 保存密码。用同一把密钥签署后续版本，才能覆盖安装并保留本机进度。签名脚本将 APK 和校验文件写入 `dist`。

在刚安装的测试设备上，可以用 `py -B tools\verify_phone.py` 通过 ADB 复验主要界面。脚本会新建几局并完成一局休闲数独。

## 学习入口

- `tools/generate_catalog.py` 固定种子生成题库，逐题校验唯一解、对称性和笼规则。运行脚本时省略 `--verify` 可重新生成题库。
- `Puzzle`、`Game` 和 `Rules` 负责规则、对局和教学提示，可通过 JVM 单元测试复现。
- `Store` 用 SQLite 保存每局状态和结算。回合计时使用单调时钟，前台每约 5 秒保存一次，落子与正常切后台会立即保存。
