# 测试与门禁（hc-bridge）

本文件是**约束**：改了哪块、必须过哪几道门、证据留在哪，写清楚；门禁不过不许装到设备、不许推 main。

一句话版本：

```bash
./scripts/gate.sh            # JVM 单测 + lint + debug/release 构建 + 模拟器仪器测试（全量门禁）
./scripts/gate.sh --fast     # 只跑 JVM 单测 + lint（改纯逻辑时够用）
```

非 0 退出 = 不过。

---

## 1. 分层与覆盖

| 层 | 位置 | 跑在哪 | 覆盖什么 |
| --- | --- | --- | --- |
| L1 JVM 单测 | `app/src/test/java/id/harness/hcbridge/logic/` | 本机（秒级） | `logic/` 下的纯计算（对比度、拖动几何、睡眠聚合、血氧分桶、手势归属）——**都不碰 Android 网络/回环端口** |
| L2 静态检查 | `app/build.gradle` 的 `lint { abortOnError true }` | 本机 | 资源/清单/API 误用；发布构建同样检查 |
| L3 仪器测试 | `app/src/androidTest/java/id/harness/hcbridge/` | **模拟器**（默认） | 长按拖动换位与持久化、竖向滑动仍滚动、图表触摸与手势归属契约、外壳三页冒烟 |
| L4 视觉验收 | 本机 `tools/verify_interactions.py`、`tools/audit_layouts.py`（`tools/` 在本仓 .gitignore 里：那是 Termux 侧脚本的位置，唯一源是 `example-user/toolkit`；构建门禁因此放在仓内 `scripts/`） | 真机 / 模拟器 | 截图逐项核对（"看起来不对"由人/截图判决，不由单测冒充） |

**L1 + L2 是每次改动的底线**；碰了触摸、布局、卡片顺序、图表绘制的改动，必须补 L3；界面上任何"观感"结论都要有 L4 的截图证据。

## 2. 每个测试文件守的是哪个回归

| 测试 | 守的问题（都真实发生过） |
| --- | --- |
| `logic/ContrastTest` | 动态配色下血氧 `90%` 标签发暗（深色 on-color 落在深色卡面上）；tooltip 同色不可见 |
| `logic/ReorderPlanTest` | 拖动换位的几何：一次一格、不越位、不跳位 |
| `logic/SleepMathTest` | 同一天多段睡眠画成一团（同源重复区间交叉）；跨零点时长算成负数；纵轴 18:00→12:00 |
| `logic/SleepMergeTest` | 睡眠被写两遍：小米已写过同段仍在写（10-10…10-21 每晩一对）；云端修订起床时间后同晩堆 3 条；起止漂移几十秒被当成新段；用空的 `clientRecordId` 删命中 0 条；小米自己一晚三条时读的时候要收敛成一条（且不能吃掉真正的夜间+午睡）；空夜体检按“起床那天”判缺、小米那份被删后这一夜要能重新被看见；库里同一段没分期时删旧写新补分期 |
| `logic/BodyMathTest` | 体成分趋势：x 轴必须按真实时间比例（等距下标会让相隔半年和相隔一天一样宽）、同一天多次称重只留最后一条、y 轴留边不裁极点、触摸吸附超距不选中、副文/tooltip 缺项省略 |
| `logic/SleepStagesTest` | Google Health 说 hcb「睡眠数据不足」（记录只有起止、没分期）：小米 `items[].state` → HC stage 的映射（拿汇总字段对出来）、按会话裁剪、碎段合并、未知不猜 |
| `logic/StageMathTest` | 睡眠分期：HC 常量口径（4=浅 5=深 6=REM，猜错会让 450 分钟报成 REM 311 分钟）、清醒/离床计入卧床不计入睡眠、未知阶段不静默丢弃、堆叠条比例和为 1、缺数据显示「—」而不是 0 |
| `logic/Spo2MathTest` | 竖条在"桶内几乎没跨度"时退化成 2px 短线（手机实机 vs 稀疏模拟器数据观感不一致） |
| `logic/UpstreamFreshnessTest` | 上游（小米运动健康）没同步时桥只会傻等：睡眠/心率/步数/血氧/云端整窗空的过期判定、夜里不误判、45 分钟内不重复催 |
| `logic/HcPermissionsTest` | 权限自检只看心率漏掉 `WRITE_SLEEP`/`WRITE_STEPS`（睡眠/步数静默写不进去，状态却写 ok-no-new）：全集缺项要算出来、每项有中文名、描述长时收口成“等 N 项” |
| `logic/NetFailureTest` | 夜间掉网/DNS 不解析被当成普通失败（`fails` 顶到 5 + 假告警）：DNS/超时/连不上/TLS 算瞬时，接口变更/解析报错仍要报警 |
| `logic/AboutInfoTest` | 设置页「关于」的时间必须按**当地时区**显示（不是构建机的 UTC）：epoch→当地格式化、拿不到显示「—」、首次安装=本次安装时只写一行 |
| `logic/GestureArbitrationTest` | 图表在 `ACTION_DOWN` 抢拦截 → 长按拖动永久失效 |
| `ReorderGestureTest` | 端到端：从**图表区域**长按拖动必须换位并写入顺序；竖向滑动必须仍然滚动 |
| `ChartTouchTest` | 同一个契约在 View 层再钉一遍（按下不打拦截 / 只横向抢 / 抬手释放 / tooltip 仍回调） |
| `ShellNavigationTest` | 外壳与三页布局坏掉时的第一道红 |

## 3. 命令

```bash
# 全量（默认挑在线模拟器跑仪器测试）
./scripts/gate.sh

# 指定设备（模拟器/真机都行；CI 或本地多设备时用）
ANDROID_SERIAL=emulator-5554 ./scripts/gate.sh
ANDROID_SERIAL=192.0.2.13:33837 ./scripts/gate.sh     # 手机（无线 adb）

# 单跑一层
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest

# 报告
app/build/reports/tests/testDebugUnitTest/index.html
app/build/reports/androidTests/connected/debug/index.html
app/build/reports/lint-results-debug.html
```

## 4. 设备矩阵

| 设备 | 用途 | 说明 |
| --- | --- | --- |
| `emulator-5554` / `emulator-5556`（API 35，x86_64） | **L3 主场地** | 仪器测试的默认目标；无手环/无 HC 数据也能跑（测试自带合成数据，不依赖真机数据） |
| 手机 PJZ110（phone） | 主设备实机、L4 视觉验收 | 无线 adb；主角色（云 → Health Connect） |

## 5. 什么时候必须重跑

- **改了 `logic/`** → L1（改了哪个模块跑哪个类即可，`--tests`）。
- **改了触摸/手势/拖动/卡片顺序** → L1 的 `GestureArbitrationTest`、`ReorderPlanTest` + L3 全部。
- **改了 `res/layout*`、主题色、图表绘制** → L2 + L3 + L4（截图）。
- **改了同步/权限/网络**（`SyncWorker`、`CloudApi`、`HcWriter`）→ 目前**没有自动化覆盖**（见 §6），必须给真实设备上的前后状态证据（同步前后条数、`app-sync-status.json`、截图）。
- **改了存储导出** → `PrivateSyncStatusTest` 与真实 Android 环境中的五连点脱敏导出验证。
- **同一候选**：本机跑过的同一版本结果直接复用，不因 SHA/阶段变化重跑全套；只有**内容**变了才补跑受影响的那一层。

## 6. 诚实的覆盖边界（还没测的）

- 同步链路：真实小米 HTTP 与 Health Connect 写入仍需使用真实 Android 环境验证。
- 存储层：`PrivateSyncStatusTest` 检查私有同步状态可读。脱敏导出仅由五连点触发。
- 账号登录（2026-10-23 补）：`LoginCookieTest` 覆盖 WebView 回传的 cookie 解析（`userId`/`passToken` 精确匹配、引号/空格/空值）。
  **真实小米登录页在 WebView 里的行为没有自动化测试**：页面是否被 UA 拦、HttpOnly cookie 能否被 `CookieManager` 读到，只能在真机上人工登录一次确认；失败就退回扫码入口。
- `Snapshot` 的缓存 TTL、并发查询、持久化覆盖率缓存没有测试。
- **内存/性能没有回归门禁**（2026-10-22 教训）：`coverage()` 整表读 124 万心率采样导致 OOM 崩溃两次，
  L1/L2 都发现不了。现在的约定：任何"扫全历史"的读法遇到高频类型（心率/血氧）只能
  「取边界一条 + 限窗统计」；改动这类读法必须在真机上连续 force-stop 启动 ≥3 次并检查
  `logcat -b crash` 无 `OutOfMemoryError`。
- 平板 `layout-sw600dp`（rail + list-detail）只有 L4 截图，没有仪器测试断言。
- **UI 新增的体成分卡/分期条/夜间生理没有仪器测试**（2026-10-21 增补）：L1 + L2 已过，L4 已在真机完成
  （截图与逐屏核对见 `docs/PLAN-2026-10-21-ui-body-night.md` §6）；**L3 仍缺**——本机没有可用模拟器
  （`emulator` 需 x86_64 宿主），下次在 PC/CI 侧补 `:app:connectedDebugAndroidTest`。
  这次 L4 抓到两个 L1/L2 抓不到的 bug（详情页标题、tooltip 回调漏分支），说明自绘 UI 的回归**只能靠看**。
- 真机重启后的 `Termux:Boot → sshd` 链路属于 phone 主机侧运维，不在本项目门禁内（见 phone 主机笔记）。
