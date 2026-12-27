# Band 本地只读接口

从调用方发起一次授权。接收应用必须由用户选择，Band 不推送数据。接收方在自己的 Manifest 中声明包可见性 `<queries><package android:name="com.codezyu.band"/></queries>`，再通过 Activity Result 注册授权入口。查询请放在 IO 协程中。

```kotlin
val requestAccess = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val uri = result.data?.data
    if (result.resultCode == Activity.RESULT_OK &&
        uri == Uri.parse("content://com.codezyu.band.health/summary")) {
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
requestAccess.launch(Intent().setClassName("com.codezyu.band","com.codezyu.band.data.GrantActivity"))
```

用户取消时返回 RESULT_CANCELED。持久只读授权可跨重启、同签名应用升级。查询时处理 SecurityException，用户可在 Band 的设备页撤销全部授权，接收方也可 releasePersistableUriPermission。撤销无法删除已被对方复制的数据。

```kotlin
val uri = Uri.parse("content://com.codezyu.band.health/summary")
contentResolver.query(uri, null, null, arrayOf("2026-12-26"), null)?.use { c ->
    if (c.moveToFirst()) {
        val i = c.getColumnIndexOrThrow("sleep_minutes")
        val minutes: Long? = if (c.isNull(i)) null else c.getLong(i)
    }
}
```

固定 URI。selectionArgs 传一个本地日期，省略时取今天。始终返回一行，除 date 均为可空 Long，0 与未知有区别。

从 1.0.6 起，原有授权继续返回前 18 列。先用空投影（`projection = null`）查询，用 `getColumnIndex("latest_hr_ms")` 是否为 -1 判断新范围是否可读。优先判断列是否存在，有列但值为 null 表示缺少记录。需要读取采样时间时，仍由用户在同一 GrantActivity 确认一次。取消不影响原有权限。未确认时显式请求新增列会抛出 SecurityException。每个接收应用分别授权。

| 字段 | 语义 |
|---|---|
| date | 手机本地日期，yyyy-MM-dd |
| sleep_start_ms / sleep_end_ms | 当天醒来的最长非午睡区间，Unix 毫秒 |
| sleep_minutes | 该段有睡眠分期依据的分钟数，扣除明确清醒和记录空档。粗略区间返回 null |
| steps | 当天累计步数，有总数时不与分时记录重复相加 |
| active_minutes | 仅设备明确报告时提供。当前手环 8 常规活动记录没有该字段，返回 null |
| last_sync_ms | 最近一次成功完成基础同步的时间，Unix 毫秒，独立于查询日期 |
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
| latest_hr_bpm | 当前查询日最后一条有效分时心率，次/分 |
| latest_hr_ms | 与 latest_hr_bpm 同一条记录的时间，Unix 毫秒 |
| last_step_minute_ms | 查询日最后一条正步数分时记录的时间，Unix 毫秒 |
| activity_sample_ms | 查询日最后一条步数、距离或消耗分时记录的时间，包含明确的零值，Unix 毫秒 |

最后四列仅在确认采样时间授权后返回。以查询日本地午夜到次日午夜为范围，跨夜睡眠中属于前一天的心率不参与当天最近值。日总量、静息心率和同步时间不会代替采样时间。步数记录不能证明连续步行，记录缺失也不能说明用户一直久坐。

均值按样本计算并四舍五入。时长累计秒数后取整分钟。缺少对应分期或采样时返回 null，明确记录的 0 仍为 0。只查询已同步的本地数据，不增加采集频率。

「设备 → 数据管理 → 撤销全部读取授权」会撤销每日摘要的持续读取权限。不向接收方暴露蓝牙地址、密钥、逐分钟心率、通知或导出文件。查询不触发蓝牙与联网。
