# 曲园自习 · Quyuan Study

曲阜师范大学图书馆的非官方安卓座位助手。选好房间和座号，在手机上查询空位、预约，或查看自己的预约记录。手机独立运行，无需电脑或自建服务器。

**Android 8.0+**　·　**简体中文**　·　**Java**　·　**CC BY-NC 4.0**

> 请遵守图书馆规定，本人按时到馆并按要求核验。上游项目明确将自动签到列为违规操作，本应用默认关闭自动签到与签退。若馆规不允许，请勿开启。

**[下载 v1.0.1 安卓安装包](https://github.com/dzsks/Quyuan-Study-Android/releases/download/v1.0.1/Quyuan-Study-v1.0.1.apk)**　可直接覆盖安装 v1.0.0。修复部分预约未能识别使用日期、导致当天手动签到按钮消失的问题。

## 界面预览

| 选择日期与自习室 | 按座号选座 | 手动签到前确认 |
|:---:|:---:|:---:|
| <img src="docs/home.png" width="245" alt="选座首页"> | <img src="docs/seats.png" width="245" alt="座位编号选择"> | <img src="docs/confirm.png" width="245" alt="含日期、房间、座号和预约编号的确认弹窗"> |

截图来自安卓模拟器，确认弹窗使用模拟预约。离线座位表中的浅绿色表示插座参考位，实际空闲情况需要联网查询。

## 使用方法

1. 在可信网络下打开「学校登录」，通过学校统一认证页面自行完成登录和验证。
2. 在「选座」选择今天或明天、房间和选座方式。支持指定座位、插座优选、随机空位。查询只读，看到结果后可以手动选择并确认预约。默认采用学校返回的首个开放时段。
3. 打开「我的预约」找到目标记录。手动签到前核对日期、房间、座号和预约编号，再点「确认签到」。座位处于使用中时可以手动签退。
4. 可设置一次性定时预约。自动签到与自动签退分别在预约记录下设置，均以北京时间执行。到「定时任务」可查看、取消或检查执行结果。

应用收录 19 间自习室。其中 15 间提供 1872 个离线座号，另外 4 间可通过实时查询选座。学校可能调整开放时间、房间和座号，最终以校方系统为准。

### 没看到手动签到按钮

打开「我的预约」并点「刷新预约记录」。当天待签到的预约显示「手动签到」，未来的预约要等到使用当天。若提示「无法确认使用日期」等，请先在学校系统核对。新版支持从预约开始时间读取日期，不会用下单时间代替。遇到日期冲突或关键信息缺失时，应用会指出需要核对的项目并停止提交。

## 先了解这些限制

- **签到对象**　手动和自动签到沿用 [上游 check_in.py](https://github.com/w1ndys/qfnu-library-book/blob/9d564298a309e1e6de0a9a2923526a60542e9a33/py/check_in.py) 的账号级请求。该请求没有指定座号的参数。提交前会重新读取记录，只有当天符合条件的预约唯一、且编号、日期、房间、座号、状态均与选择匹配时才会继续。目标不明确时请在学校系统办理。签退按预约编号提交。
- **后台执行**　每类仅保留一项一次性任务。请允许闹钟、通知和后台运行。手机断网、关机、省电限制、强行停止、学校登录过期都可能导致失败。延迟超过 90 秒会跳过。结果不明时先查校方记录，应用不会自动重发。
- **隐私与网络**　学校登录页使用 HTTPS。图书馆业务接口使用 HTTP，登录凭据及预约信息存在被读取或篡改的风险，请在可信网络使用。应用不保存学号和密码，使用 Android Keystore 保护本机登录凭据。退出或重新登录会清除本机任务和执行记录，不会取消校方已有预约。
- **使用范围**　仅供个人学习、非商业用途。项目与学校及图书馆没有官方隶属或背书关系。真实账号的操作结果需要以学校页面为准。

## 安装与构建

从 [Releases](https://github.com/dzsks/Quyuan-Study-Android/releases) 下载签名 APK 后在安卓手机打开即可。也可以使用 Android Studio 打开本仓库，或用命令行构建。

需要 JDK 17、Android SDK Platform 34 和 Build Tools 34.0.0。仓库提供 Gradle 8.9 启动脚本，首次构建需要联网下载组件。

**Windows**

```powershell
.\gradlew.bat :app:assembleDebug
```

**macOS / Linux**

```bash
bash gradlew :app:assembleDebug
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。正式包名为 `cn.study.quyuan`，调试包名带 `.dev` 后缀。发布请在 Android Studio 中选择 Generate Signed App Bundle or APK，并妥善保留自己的签名密钥。不同证书签出的安装包无法直接覆盖升级。

### GitHub Actions

在 Actions 页打开 **Build Android APK**，选择 **Run workflow**。构建完成后从 Artifacts 下载 `quyuan-debug-apk`。工作流只生成调试包，不连接学校、不操作账号、不创建 Release。不同运行可能使用不同调试证书。

## 维护

| 位置 | 用途 |
|---|---|
| `app/src/main/java/cn/study/quyuan/MainActivity.java` | 选座、预约记录、操作确认和定时设置 |
| `LoginActivity.java`、`Session.java` | 学校登录和本机凭据保护 |
| `Library.java`、`Actions.java` | 接口适配、实时空位与预约复核 |
| `Plans.java`、`PlanReceiver.java` | 闹钟、后台任务和结果通知 |
| `app/src/main/assets/rooms.json` | 随包提供的座位目录 |

常规编译无需 Python。要重建座位目录，请将 [上游项目](https://github.com/w1ndys/qfnu-library-book) 放在本项目旁边的 `qfnu-library-book` 目录，执行 `python build_catalog.py`。若上游数据变化，请先核对映射关系和脚本中的数量校验。

反馈问题时请提供系统版本、操作步骤和脱敏后的提示。请勿上传学号、密码、登录凭据、带票据的跳转地址或个人预约截图。

## 来源与许可

基于 [W1ndys / qfnu-library-book](https://github.com/w1ndys/qfnu-library-book) 改编，感谢原作者 [sakurasep](https://github.com/sakurasep) 和各位贡献者。安卓端重写了界面、登录、座位选择和定时流程。详见 [改编说明](NOTICE.md) 与 [上游许可](LICENSE)。遵循 [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/)，请保留署名、注明修改，仅供非商业使用。
