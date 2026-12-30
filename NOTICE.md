# 来源与改编

- 原作 [sakurasep / qfnuLibraryBook](https://github.com/sakurasep/qfnuLibraryBook)。
- 改编依据为 [W1ndys / qfnu-library-book](https://github.com/w1ndys/qfnu-library-book/tree/9d564298a309e1e6de0a9a2923526a60542e9a33)，版本 9d564298a309e1e6de0a9a2923526a60542e9a33。
- 座位数据合并上游主版与 [CunchuanHuang](https://github.com/CunchuanHuang) 提供的 v3.1。分布图将 [上游座位矩形](https://github.com/w1ndys/qfnu-library-book/tree/9d564298a309e1e6de0a9a2923526a60542e9a33/v3.1/json/seat_info) 转为中心点坐标，用 Android Canvas 重新绘制。其他贡献者与贡献详见 [上游说明](https://github.com/w1ndys/qfnu-library-book/blob/9d564298a309e1e6de0a9a2923526a60542e9a33/README.md)。

本次改编以 Java 实现 Android 客户端，保留座位查询、预约、签到、签退的请求约定，新增逐条核对、独立开关和单次闹钟。移除历史座位状态，改用学校页面手动登录。未移植自动处理验证或第三方推送。

上游作品及本项目的改编内容采用 [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/)，保留原仓库的 LICENSE 文件。学校名称仅用于说明适用范围，不代表学校或原作者为本项目背书。

随仓库分发的 Gradle Wrapper 由 Gradle 项目提供，适用 [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)，见 [Gradle 8.9 许可](https://github.com/gradle/gradle/blob/v8.9.0/LICENSE)。
