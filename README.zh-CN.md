# Health Bridge

[English](README.md) · [原项目 README](README.upstream.md) · [MIT 许可证](LICENSE)

Health Bridge 是 Android 端实验性健康数据桥接应用。它从小米健康云读取支持的健康记录并写入 Health Connect，保留官方小米运动健康 App 和已有手环配对，不需要 Root 或独立服务器。

> **来源声明：本项目并非从零开发。** 它是 [OhiyoX/xiaomi-health-connect-bridge](https://github.com/OhiyoX/xiaomi-health-connect-bridge) 的修改版 Fork，基于原项目提交 [9738511](https://github.com/OhiyoX/xiaomi-health-connect-bridge/commit/9738511c4869d9a4711ccda64e9b2f619a39795b)。原作者为 OhiyoX，原始 MIT 版权和许可证完整保留于 [LICENSE](LICENSE)，协议实现的第三方参考资料及许可声明保留于 [NOTICE.md](NOTICE.md)。本项目与小米、Google 无官方关联。

## 0.9.5 修复

- 步数、距离改为小时级来源判断，不再因旧桥接的一条记录跳过全天。开启小米云优先时允许与旧桥接来源共存；小米运动健康及本应用无法识别的旧记录仍阻挡重叠时段。请在 Health Connect 活动来源将本应用排在旧桥接之前；读取原始记录的应用可能看到重复。不会删除其他应用的记录。
- 活动热量按小时使用稳定 ID 和递增版本，允许同一小时持续更新；仍保留重叠来源的保守保护。
- 界面步数、距离跟随系统来源优先级；睡眠显示最近起床日的主要会话、有分期时展示实际睡眠，血氧标注最新采样时间，热量明确标注活动消耗。

### 0.9.4 登录修复

小米官方账号登录页使用独立 CDN 载入必要的脚本与样式，0.9.3 的限制导致页面一直加载。新版仅允许该精确官方 CDN 主机的已确认 HTTPS 静态资源路径（GET/HEAD 子资源），不改变认证页面导航或凭据域名限制。实际登录仍需真机验证。

### 0.9.3 改进

| 功能 | 改进点 |
| --- | --- |
| UI | 新图标、现代化深浅色界面、中英文切换 |
| 登录 | 二维码登录与本人在小米官方 HTTPS 页面登录 |
| 同步中心 | 每项指标的云端样本时间、抓取与提交数量、跳过原因及执行耗时 |
| 后台同步 | 合并重复任务、取消不误计失败、有限重试、暂停和恢复 |
| 来源管理 | 默认保守补缺，可选小米云步数优先；不会自动删除其他来源的数据 |
| 历史数据 | 1–365 天日期区间、30 天分片、持久化进度、断点续传、无样本日期提示 |
| 调试 | 本地诊断、设置页图标五连点脱敏日志导出 |
| 隐私 | 会话本机加密保存，关闭原项目 Android 端 MCP、NAS 远端共享和自动公开日志导出 |

原项目的服务器及 MCP 相关源码仍保留以便追溯历史，并非本 Fork 推荐或启用的 Android 功能。

## 使用

1. 保留小米运动健康和手环现有配对，先确认官方 App 的云端同步状态。
2. 手机需要 Android 9（API 28）及以上且支持 Health Connect。
3. 在 Health Bridge 中授权，亲自在小米官方页面登录或扫码；不要把密码、验证码、登录二维码或 Token 发给任何人。
4. 先手动同步一次，再依据指标报告决定是否回补历史。
5. 若 OPPO Health 等来源与小米步数冲突，可开启小米云步数优先，并在系统 Health Connect 中调整来源优先级。旧 Bridge 若仍在同步，请先停止它，避免两个 Bridge 同时写入。不要仅为安装本应用而删除小米 App 或重新配对。

### 排查问题

设置页顶部 Health Bridge 图标 4 秒内连续点 5 次，Android 10+ 会在 Downloads/HealthBridge 保存脱敏文本报告，Android 9 使用系统保存选择器。报告含同步状态、时间、数量与固定错误分类，不含密码、Token、账号标识和原始测量值。分享前请自行检查，避免在公开 Issue 中发布个人或敏感内容。

小米云可能尚未上传新样本；同步完成不代表数据实时更新。非官方接口或登录页面更改后也可能失效。若账号登录页面受限制，尝试二维码登录。

## 构建和验证

使用 JDK 17、Android SDK 36、Gradle 8.13 Wrapper：

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease :app:assembleDebugAndroidTest
```

发布 APK 需要使用自己的签名密钥。签名密钥、账号信息、调试日志、本机 SDK 配置与构建产物不能提交仓库。

0.9.3 已完成构建，549 项 JVM 单测、release lint 和 Android 测试 APK 编译通过；**尚无本构建环境的真机登录、Health Connect 写入、UI 运行或端到端速度验证**。适配国行小米手环 11 陶瓷版是目标场景，不代表已经验证所有设备或账号地区。去除了原项目唤醒阶段固定 25 秒等待和冗余请求，实际速度以设备日志为准。

## 自动构建与 Release

详见 [RELEASE.md](RELEASE.md)：版本标签触发测试、编译、验签并发布 beta APK；签名配置由仓库主人保管，不提交密钥。

## 致谢与免责

原项目 [OhiyoX/xiaomi-health-connect-bridge](https://github.com/OhiyoX/xiaomi-health-connect-bridge) © 2026 OhiyoX，适用 MIT 许可。感谢原作者和 [NOTICE.md](NOTICE.md) 所列公开协议研究项目。本项目仅用于访问你有权访问的健康数据；使用非官方接口，可能随服务变更失效。软件按现状提供，并不构成医疗建议或完整安全保证。
