# Band 本地只读接口

## 基础摘要 v1

从调用方发起一次授权。接收应用必须由用户选择，Band 不推送数据。接收方在自己的 Manifest 中声明包可见性 `<queries><package android:name="com.codezyu.band"/></queries>`，再通过 Activity Result 注册授权入口。查询请放在 IO 协程中。

```kotlin
val requestAccess = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val uri = result.data?.data
    if (result.resultCode == Activity.RESULT_OK &&
        uri == Uri.parse("content://com.codezyu.band.health/days")) {
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
requestAccess.launch(Intent().setClassName("com.codezyu.band","com.codezyu.band.data.GrantActivity"))
```

用户取消时返回 RESULT_CANCELED。持久只读授权可跨重启、同签名应用升级。查询时处理 SecurityException，用户可在 Band 的设备页撤销全部授权，接收方也可 releasePersistableUriPermission。撤销无法删除已被对方复制的数据。

```kotlin
val uri = Uri.parse("content://com.codezyu.band.health/days")
contentResolver.query(uri, null, null, arrayOf("2026-12-26"), null)?.use { c ->
    if (c.moveToFirst()) {
        val i = c.getColumnIndexOrThrow("sleep_minutes")
        val minutes: Long? = if (c.isNull(i)) null else c.getLong(i)
    }
}
```

固定 URI。selectionArgs 传一个本地日期，省略时取今天。始终返回一行，除 date 均为可空 Long，0 与未知有区别。

| 字段 | 语义 |
|---|---|
| date | 手机本地日期，yyyy-MM-dd |
| sleep_start_ms / sleep_end_ms | 当天醒来的最长非午睡区间，Unix 毫秒 |
| sleep_minutes | 该段有睡眠分期依据的分钟数，扣除明确清醒和记录空档。粗略区间返回 null |
| steps | 当天累计步数，有总数时不与分时记录重复相加 |
| active_minutes | 仅设备明确报告时提供。当前手环 8 常规活动记录没有该字段，返回 null |
| last_sync_ms | 最近一次成功完成基础同步的时间，Unix 毫秒，独立于查询日期 |

## 扩展摘要 v2

从 Band 1.0.3 起，可以单独请求扩展摘要。两个 URI 分别授权。旧版持久授权和原有七列保持不变。发起请求时将下列 Intent 交给相同的 Activity Result 启动器。

```kotlin
val v2 = Uri.parse("content://com.codezyu.band.health/days-v2")
val request = Intent().setClassName("com.codezyu.band","com.codezyu.band.data.GrantActivity")
    .putExtra("summary_version", 2)
```

核对返回的 URI 后再取得持久只读权限。旧客户端可能只返回 v1。拒绝或取消 v2 不影响 v1。查询参数和日期归属与 v1 一致。v2 的前七列与 v1 相同，后面按顺序追加以下可空 Long 列。

| 字段 | 语义 |
|---|---|
| resting_hr_bpm | 手环报告的静息心率当日均值，次/分 |
| sleep_avg_hr_bpm | 当天醒来的主睡眠起止区间内心率样本均值，含前一自然日晚间的记录，次/分 |
| stress_avg | 当日压力分值均值 |
| hrv_avg_ms | 当日手环睡眠摘要 avgHrv 的均值，沿用 Band 的毫秒单位。手环未注明算法，不能认定为 RMSSD 或 SDNN，避免跨来源比较 |
| spo2_avg_pct | 当日血氧饱和度均值，百分数 |
| deep_sleep_minutes | 主睡眠深睡分钟 |
| light_sleep_minutes | 主睡眠浅睡分钟 |
| rem_sleep_minutes | 主睡眠快速眼动分钟 |
| awake_minutes | 主睡眠明确清醒分钟 |
| nap_minutes | 当日明确标注的午睡合计分钟 |
| active_energy_kcal | 当日活动热量，千卡。取手环累计量和已入库分时之和中的较大值 |

均值按样本计算并四舍五入。时长累计秒数后取整分钟。缺少对应分期或采样时返回 null，明确记录的 0 仍为 0。只查询已同步的本地数据，不增加采集频率。

「设备 → 数据管理 → 撤销全部读取授权」会撤销两个版本的授权。两个版本均不向接收方暴露蓝牙地址、密钥、逐分钟心率、通知或导出文件。查询不触发蓝牙与联网。
