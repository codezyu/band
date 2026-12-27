# 光谱 · 华为手环 8

[下载表盘包](../app/src/main/assets/Band-Spectrum.hwt) · [构建脚本](../tools/spectrum.cjs)

屏幕规格为 HWHD07，194 × 368 像素。白色大字是小时，青绿到蓝紫的大字是分钟。顶部显示日期、星期和电量，下面是心率、气温、步数和睡眠。预览使用示例数据，手环使用实际时间与设备提供的数据。气温需要同步天气。实际字体和可显示的指标取决于固件。

1. 打开「设备 → 手环 → 表盘」，点「预览表盘」。
2. 确认配对的是华为手环 8，点「安装到手环」。传输期间保持手环在手机附近。
3. 在已安装列表中选择「使用」。若手环没有立即更新列表，点「从手环读取表盘」再确认。

导入其他文件可点「选择本地 .hwt 表盘」。Band 先读取包内封面或小图，未提供封面时尝试解码 HWHD07 的内嵌缩略图。安装成功后按手环实际返回的 ID 与版本在手机上保存预览。已安装列表和名称查询没有图片字段，因此没有本机封面的表盘不会出现猜测的配图。

## 读取已安装列表

打开预览只读取手机上的表盘文件。点「从手环读取表盘」时，Band 在支持的连接上先查询表盘参数（`27/01`），再请求列表（`27/02`）。原有请求收到 `186A4` 时，仅对列表改用另一种常规参数再读一次。两种参数见[腕镜的列表请求说明](https://github.com/Escosis/WristMirror/blob/ca4f43894c3fc5c99d5f6252a44ae335da5e7087/app/src/main/java/io/github/escosis/hwtfaceswap/transport/WatchfaceManager.java#L479-L482)。本次连接会记住已成功的参数。

如果仍显示 `27/02 · 186A4`，表示手环拒绝提供列表，不能据此判断存储已满。可以继续预览本地表盘。请保留配对和已安装表盘，反馈时提供固件版本和错误编号即可。

## 重新生成

使用 Node.js 22、`@napi-rs/canvas@0.1.80` 和 [Huawei Watchface Editor](https://github.com/404foundOwO/huawei-watchface-editor/tree/b7de0c6dea454f281a6b92c78bb94d77ed912b4c)。后者只用作离线打包工具。要求 Node.js 能解析 canvas 依赖，预览图中的中文示例使用本机可用的中文字体。

```sh
node tools/spectrum.cjs ../huawei-watchface-editor ./output
node ../huawei-watchface-editor/editor/test-core.js ./output/Band-Spectrum.hwt
```

构建脚本自己绘制数字、图标和电量条，嵌入 126 × 238 的切换缩略图及手机端封面，并回读核对二进制和字段。温度与睡眠字段参考 [HWHD07 数据源定义](https://github.com/WZY032013/huawei-band-watchface/blob/f1a72bbf491030fcf9488fe9731eb925453cfa25/src/hbf/format.py)。表盘已经过文件和协议样例验证，实机兼容性仍需确认。
