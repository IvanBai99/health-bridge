<div align="center">

<img src="docs/media/health-bridge-icon.svg" width="92" alt="Health Bridge 应用图标">

# Health Bridge

**让小米健康数据接入 Android Health Connect。**

[![Android build](https://github.com/IvanBai99/health-bridge/actions/workflows/android-release.yml/badge.svg)](https://github.com/IvanBai99/health-bridge/actions/workflows/android-release.yml)
[![Releases](https://img.shields.io/github/v/release/IvanBai99/health-bridge?include_prereleases&label=release)](https://github.com/IvanBai99/health-bridge/releases)
[![License: MIT](https://img.shields.io/badge/license-MIT-green)](LICENSE)

[下载 APK](https://github.com/IvanBai99/health-bridge/releases) · [English](README.md) · [源码构建](#源码构建)

</div>

Health Bridge 是一个非官方、开源的 Android 应用，将**小米健康云端的支持数据写入 Health Connect**。保留官方小米运动健康 App 和手环已有配对，无需 Root、独立服务器或直接连接蓝牙设备。

> **Beta 版本：** 小米私有云接口和不同地区的登录流程可能发生变化。本项目处于实验性阶段，并非小米或 Google 官方产品。

## 两种模式，按你的需求使用

| 完整模式 | 简洁模式 |
| :--- | :--- |
| 查看 Health Connect 的健康指标、日期趋势及真实睡眠分期。概览和数据页可分别选择、隐藏、排序指标。 | 专注数据桥接，只保留连接状态、立即同步、自动同步和历史导入，不在首页展示个人健康数值或图表。 |

两种模式使用同一套同步逻辑。切换模式、隐藏某个指标，不会停止对应数据同步或删除已有记录。

<details open>
<summary>界面设计预览 · 明暗主题</summary>

![完整模式的浅色和深色设计概念](docs/media/full-mode-concept.webp)

![简洁模式设计概念](docs/media/bridge-mode-concept.webp)

*以上为 UI 设计概念，使用虚构示例数据，实际页面及可用记录可能不同。*

</details>

## 界面改进（v0.9.7）

总览使用等尺寸卡片、紧凑日期与同步状态，数据页采用简洁列表，详情页采用独立数值和统计卡片。睡眠色带依据真实分期绘制，未记录的阶段不推测。正常界面不再展示逐条采样明细。新图标支持 Android 自适应及主题图标。

## 主要功能

- **单向桥接：** 小米健康云 → Android Health Connect，支持手动和定时后台同步。
- **历史导入：** 自定义 1–365 天范围，或快捷选择 90/365 天；支持暂停、继续和持久化进度。
- **来源管理：** 按小时补充缺失活动数据，可选小米云步数和距离优先，保留其他应用已有记录。
- **健康数据浏览：** 日期与趋势切换、真实睡眠分期及多晚入睡/醒来时间、血氧离散采样、保留缺失区间的心率图表。
- **个性化：** 完整/简洁模式，独立指标排序与显隐，中英文，默认跟随系统明暗主题。
- **隐私与安全：** 本机加密保存小米会话，移除 MCP、NAS、远端管理及独立健康数据服务器；仅在主动触发时本地导出脱敏诊断。

## 数据流向

```mermaid
flowchart LR
  W[手环] --> M[官方小米运动健康]
  M --> X[小米健康云]
  X -->|经授权的 HTTPS 读取| B[Health Bridge]
  B -->|写入支持记录| H[Android Health Connect]
  H --> A[获得授权的健康应用]
```

Health Bridge 不替代小米运动健康，也不改变手环配对。小米运动健康需要先把记录上传到小米云端。桥接同步成功，并不代表每种指标都产生了新的云端样本。

## 支持的数据类型

当前源码包含以下 **15 类 Health Connect 记录的写入路径**。实际可用数据取决于设备、云端字段、Android 授权和 Health Connect 版本。

| 分类 | 数据类型 |
| :--- | :--- |
| 活动 | 步数、距离、活动热量 |
| 生理与睡眠 | 心率、血氧、睡眠（有分期时包含分期）、呼吸率、心率变异性 HRV |
| 体成分 | 体重、体脂率、基础代谢、骨量、去脂体重、体水分、身高 |

呼吸率及 HRV 来源于可用的夜间睡眠观测数据；身高可能由体秤已有数据推导；BMI 根据身高和体重计算，不是独立导入类型。不同设备不一定提供全部字段，无数据时明确显示不可用，不虚构记录。

目前**不从小米云导入**单独的运动会话、全天总消耗、专有压力/活力评分或运动轨迹。

## 快速开始

1. 在 [Releases](https://github.com/IvanBai99/health-bridge/releases) 下载已签名 APK。
2. 保留小米运动健康和手环配对，确认云端数据已更新。
3. 在支持 Health Connect 的 Android 9+ 手机打开应用，亲自扫码或使用小米官方账号页面登录，并授予相应的 Health Connect 权限。
4. 点击「立即同步」，先核对当天数据，再进行长期历史导入。
5. 如其他应用也写入活动数据，可在「设置 → 数据来源」选择补缺或小米云优先。开启后需要在 Android Health Connect 调整适当的数据来源顺序；直接读取原始记录的其他应用仍可能看到重叠数据。

同一包名和签名的新版本支持直接覆盖安装，无需重新配对。如果手机另有老版本桥接应用，请先停止其自动同步，避免两个桥接工具同时写入。

### 隐私与排查问题

- 账号由你在手机上本人登录。不要向任何人发送密码、验证码、会话 Token 或登录二维码。
- 在设置页的 Health Bridge 图标 4 秒内连点 5 次可本地导出脱敏诊断（Android 10+ 保存到 Downloads/HealthBridge；Android 9 通过系统保存对话框）。不包含原始健康测量值与账号凭据。分享前请自行核对，不要把个人日志发到公开 Issue。
- 云端暂无新数据时，打开小米运动健康等待其上传；账号失效时重新登录。官方网页登录有兼容问题时可尝试扫码。
- 后台同步可能受 Android 省电、网络、后台限制延迟；间隔是计划调度，不是精确闹钟。
- 安全问题报告见 [安全与隐私说明](SECURITY.md)。

## 源码构建

环境要求：JDK 17、Android SDK Platform 36、Android Build Tools、Gradle Wrapper 8.13。

```bash
git clone https://github.com/IvanBai99/health-bridge.git
cd health-bridge
bash ./gradlew :app:testDebugUnitTest :app:assembleRelease :app:assembleDebugAndroidTest
```

本地 Release 构建默认未签名，正式发布使用自己的安全签名密钥。不要提交密钥、账号信息、诊断日志或本机配置。[自动化构建与签名](RELEASE.md) 介绍 GitHub Actions 工作流和发布验证流程。

**验证范围：** v0.9.7 本地 172 项 JVM 单测、Release lint、APK 构建及 Android 仪器测试 APK 编译通过。这不等于仪器测试已在手机运行。具体账号地区登录、设备的 Health Connect 同步行为及新版真实界面仍需真机验证。见 [界面验收清单](docs/UI-acceptance.md)。

## 致谢与许可证

本项目是 [OhiyoX/xiaomi-health-connect-bridge](https://github.com/OhiyoX/xiaomi-health-connect-bridge) 的修改版 Fork，基于 [上游提交 9738511](https://github.com/OhiyoX/xiaomi-health-connect-bridge/commit/9738511c4869d9a4711ccda64e9b2f619a39795b)。感谢原作者及公开协议研究项目的工作。

原始版权 © 2026 OhiyoX，保留 [MIT 许可证](LICENSE)、[第三方许可与出处](NOTICE.md) 和[原项目 README](README.upstream.md)。仅用于访问你有权访问的健康数据；本项目不提供医疗建议，也不保证数据完整性。
