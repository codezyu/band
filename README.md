# Band

为华为手环 8 开发的独立 Android 客户端。Kotlin 和 Jetpack Compose 负责界面、蓝牙与设备交互，Rust 负责活动记录解码、跨日睡眠统计与 SQLite 存储。适用于 Android 8.0 及以上的 ARM64 手机，另含 x86_64 模拟器版本的原生库。

[下载最新正式版](https://github.com/codezyu/band/releases/latest) · [本地只读接口](docs/health-provider.md) · [验收记录与实测说明](docs/validation.md) · [来源与许可](NOTICE.md)

## 首次连接

1. 打开手机蓝牙。让手环进入配对界面，暂时停止其他可能抢占连接的应用。
2. 打开 Band，选择「添加手环 → 搜索附近手环」，允许访问附近设备。在 Android 11 及以下系统，蓝牙扫描需要位置权限。
3. 选择对应的手环，在手环屏幕上确认。首次连接会尝试同步最近三天的手环记录，之后按时间增量读取并覆盖重叠时间戳。
4. 从设备页查看上次同步时间、固件和电量。断开蓝牙后仍能查看本机历史。默认打开应用时按需同步，定时任务约每两小时一次，可在「设备 → 同步方式」关闭或调整。

如果原绑定阻止重新配对，请先核对手环端的换机选项。恢复出厂设置会清除手环数据，Band 不会代为重置。移除本机配对只删除本机连接信息。此客户端不迁移华为运动健康的历史数据。

## 数据与功能边界

- 健康页按日期展示设备实际返回的记录，支持日内图表、趋势和原始值。数值缺失不作零处理。部分指标和所有设备控制均依赖具体固件。
- 睡眠记录按醒来的本地日期归档。相邻片段间隔不超过 90 分钟时合并为同一段，空档不计入时长。分期优先于粗略起止区间。只有区间时不能判断清醒时长，图表以灰色标记。仅在手环提供明确标记时标为午睡。
- 设备页支持调整监测与佩戴设置、读写普通闹钟、管理本地 .hwt 表盘。未能确认协议的亮度、熄屏时长、常亮与振动强度请在手环上设置。显示的设置值指本应用上次写入结果。固件未报告的功能不强行写入。
- 应用不会自动上传数据。使用 Android 系统文件选择器导出 JSON、CSV 或 SQLite 记录。恢复 SQLite 备份将替换本地健康记录。备份不含配对密钥。授权给其他应用的每日摘要可在数据管理页撤销。
- 只在「设备 → 应用更新」手动操作时联网。通过 GitHub 获取正式版、校验摘要与签名并交由系统安装。没有账号、广告、分析 SDK、位置采集或消息转发。
- 非华为官方客户端。手环测量仅供日常参考。自动化测试使用协议样例和模拟器，无法代替真机配对、整夜睡眠与耗电测试。

## 本地构建

需要 JDK 17、Android SDK 35、NDK 27.3.13750724、Python 3 及 Rust 1.88.0。设置 ANDROID_HOME 和 ANDROID_NDK_HOME，仓库包含 Gradle Wrapper。

```sh
rustup target add aarch64-linux-android x86_64-linux-android
cargo test --manifest-path core/Cargo.toml --locked
python3 tools/native.py
./gradlew :app:testDebugUnitTest :app:assembleDebug
./gradlew :app:connectedDebugAndroidTest
```

Windows 使用 python 和 gradlew.bat。最后一步需要模拟器。仅运行模拟器时可用 `python3 tools/native.py x86_64`。正式构建请生成两种架构，再执行 `./gradlew :app:assembleRelease`。发布 APK 使用独立的持久签名，签名材料不会入库。正式版标签为 v主.次.补丁，versionCode 为 主×10000 + 次×100 + 补丁。安装包名为 Band-v主.次.补丁.apk。

本项目按 [AGPL-3.0-or-later](LICENSE) 发布，华为协议及部分测试改编自 Gadgetbridge 0.95.1。
