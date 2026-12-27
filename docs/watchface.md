# Band 表盘 · 华为手环 8

[雪雾工厂](../app/src/main/assets/Band-Frostworks.hwt) · [辉光池](../app/src/main/assets/Band-GlowPool.hwt) · [终末地](../app/src/main/assets/Band-Frontier.hwt) · [雪豹](../app/src/main/assets/Band-SnowLeopard.hwt) · [日照金山](../app/src/main/assets/Band-Summit.hwt)

五款均使用 HWHD07，194 × 368 像素。时间、消耗千卡、心率、剩余电量和气温来自手环。手机封面和手环选择界面使用示例数据，实际字体和刷新频率由固件决定。若手环支持，可在「设备 → 健康监测」开启连续测量及实时心率。气温需要「设备 → 天气同步」开启并成功下发。

1. 打开「设备 → 表盘」，左右滑动选择一款，点「预览表盘」。雪雾工厂和辉光池可以分别预览四个状态。
2. 确认配对的是华为手环 8，点「安装到手环」。传输期间保持手环在手机附近。
3. 在已安装列表中选择「使用」。若手环没有立即更新列表，点「从手环读取表盘」再确认。

导入其他文件可点「选择本地 .hwt 表盘」。Band 先读取包内封面或小图，未提供封面时尝试解码 HWHD07 的内嵌缩略图。安装成功后按手环实际返回的 ID 与版本在手机上保存预览。已安装列表和名称查询没有图片字段，因此没有本机封面的表盘不会出现猜测的配图。

## 雪雾工厂和辉光池

**雪雾工厂**按手环提供的当日热量进度驱动灯光。传送桥先亮，约 40% 后厂房通电，约 60% 后翼楼和塔身逐步点亮，达标时塔顶亮起。表盘用多张透明进度切片表现亮灯顺序，亮起范围按像素推进。预览使用 500 千卡举例，实际使用手环提供的热量比例。目标由固件根据步数目标换算，安装表盘不会设置目标。

**辉光池**按手环本地时间切换。07:00 起蓝色正常，17:00 起橙色预警，19:00 起红环蓝心，21:00 起全红至次日 07:00。红色表现的是时间变化，和心率、热量、健康风险无关。

两款表盘的电量数字和进度条分别取手环电量及电量比例。电量背景按手环提供的 0%、10%、20% 三档显示红色。预览按上界分档模拟，实际 20% 到 21% 的切换需要在对应固件上确认。预览切换不会修改安装包，每个主题只需安装一份。

## 更换照片

选择「雪豹」或「日照金山」，点「更换背景」，从系统文件选择器选取图片。拖动取景，双指或滑块缩放，确认「使用照片」后可预览。两款背景独立保存。可点「恢复默认背景」还原当前模板。更换和还原只修改手机上的模板，点「安装到手环」后才会传输。

Band 在本机保存裁剪结果，生成表盘背景、手环缩略图和手机封面。照片不会上传。替换背景保留原有动态数据层。

## 传输中断

百分比表示手机已发送的进度。Band 按手环请求的范围和分包间隔发送，可按手环请求补发数据。发完以后仍要等待手环回执并核对列表。传输长时间没有进展时会停止并释放当前连接。保持连接模式随后会自动重连，不会自动重复安装。

若重试时出现 `28/02 · 100004`，表示本次提交文件信息时被拒绝。请先等手环退出上次传输，重新连接后读取表盘列表，确认是否已安装。这个错误不足以判断容量或账号情况。

## 读取已安装列表

打开预览只读取手机上的表盘文件。点「从手环读取表盘」时，Band 在支持的连接上先查询表盘参数（`27/01`），再请求列表（`27/02`）。原有请求收到 `186A4` 时，仅对列表改用另一种常规参数再读一次。两种参数见[腕镜的列表请求说明](https://github.com/Escosis/WristMirror/blob/ca4f43894c3fc5c99d5f6252a44ae335da5e7087/app/src/main/java/io/github/escosis/hwtfaceswap/transport/WatchfaceManager.java#L479-L482)。本次连接会记住已成功的参数。

如果仍显示 `27/02 · 186A4`，表示手环拒绝提供列表，不能据此判断存储已满。可以继续预览本地表盘。请保留配对和已安装表盘，反馈时提供固件版本和错误编号即可。

## 重新生成

雪雾工厂、辉光池使用[无字场景与字形](../tools/watchface-art/endfield)、[生成器](../tools/endfield.cjs)和[回读验证](../tools/check-endfield.cjs)。与下文旧款生成器使用相同的 Node.js 环境和表盘编辑器版本。

```sh
node tools/endfield.cjs ../huawei-watchface-editor ./output
node tools/check-endfield.cjs ../huawei-watchface-editor ./output
node ../huawei-watchface-editor/editor/test-core.js ./output/Band-Frostworks.hwt ./output/Band-GlowPool.hwt
```

把输出目录的两份 `.hwt` 和八张 `.webp` 放入 `app/src/main/assets`。预览图由实际二进制图层回读渲染，只有温度使用近似固件字体。手环选择缩略图、手机封面和预览状态图包含示例数值，实际运行时使用手环的控件。表盘切换无需手机按时推送图片。

数据编号依据华为 [Theme Studio](https://developer.huawei.com/consumer/cn/doc/Tools-Library/theme_download-0000001050424897/) 11.0.20.310 的 Fara 规格。时间四位为 59–62，十二时辰为 99，热量及比例为 1 和 158，心率为 2，气温为 4，电量、档位和比例为 9、54、163。参见[手环能力](https://developer.huawei.com/consumer/cn/doc/content/194-capability-0000001591976781/)、[数值类型](https://developer.huawei.com/consumer/cn/doc/content/value-type-0000001529974532/)及[容量计算规则](https://developer.huawei.com/consumer/cn/doc/content/constraints-0000001580893701/)。

### 终末地、雪豹和日照金山

原三款使用[构建脚本](../tools/watchfaces.cjs)。

使用 Node.js 22、`@napi-rs/canvas@0.1.80` 和 [Huawei Watchface Editor](https://github.com/404foundOwO/huawei-watchface-editor/tree/b7de0c6dea454f281a6b92c78bb94d77ed912b4c)。后者只用作离线打包工具。要求 Node.js 能解析 canvas 依赖，预览图中的中文示例使用本机可用的中文字体。

```sh
node tools/watchfaces.cjs ../huawei-watchface-editor ./output
node ../huawei-watchface-editor/editor/test-core.js ./output/Band-Frontier.hwt
node ../huawei-watchface-editor/editor/test-core.js ./output/Band-SnowLeopard.hwt
node ../huawei-watchface-editor/editor/test-core.js ./output/Band-Summit.hwt
```

脚本从 `tools/watchface-art` 读取画面，绘制数字和图标，嵌入 126 × 238 的切换缩略图及手机端封面，并回读核对二进制和字段。将输出中的三个 .hwt 和两组 -overlay.png、-sample.png 放入 `app/src/main/assets`。数据字段参考 [HWHD07 数据源定义](https://github.com/WZY032013/huawei-band-watchface/blob/f1a72bbf491030fcf9488fe9731eb925453cfa25/src/hbf/format.py)。表盘已通过文件检查，实机兼容性仍需确认。
