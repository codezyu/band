# Band 本地只读接口

接收应用必须由用户选择。接收方在自己的 Manifest 中声明包可见性 `<queries><package android:name="com.codezyu.band"/></queries>`，再通过 Activity Result 注册授权入口。查询请放在 IO 协程中。

## 每日摘要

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
| steps | 当天最近一条 total_steps 与分时步数合计中的较大值，只有一项则取该项，两项均缺失时为 null |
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
| active_energy_kcal | 当地自然日内 energy 原始值求和后整除 1000 得到的千卡。无分时记录时为 null |
| latest_hr_bpm | 当前查询日最后一条有效分时心率，次/分 |
| latest_hr_ms | 与 latest_hr_bpm 同一条记录的时间，Unix 毫秒 |
| last_step_minute_ms | 查询日最后一条正步数分时记录的时间，Unix 毫秒 |
| activity_sample_ms | 查询日最后一条步数、距离或消耗分时记录的时间，包含明确的零值，Unix 毫秒 |

最后四列仅在确认采样时间授权后返回。以查询日本地午夜到次日午夜为范围，跨夜睡眠中属于前一天的心率不参与当天最近值。日总量、静息心率和同步时间不会代替采样时间。步数记录不能证明连续步行，记录缺失也不能说明用户一直久坐。

均值按样本计算并四舍五入。时长累计秒数后取整分钟。缺少对应分期或采样时返回 null，明确记录的 0 仍为 0。只查询已同步的本地数据，不增加采集频率。

## 分时记录

从 1.0.11 起，在同一个 GrantActivity 的请求 Intent 中加上 `putExtra("com.codezyu.band.health.TIMELINE", true)` 可单独申请含分时记录的授权。确认授权后，结果 Intent 也会携带这个布尔值。接收方照常保存同一 URI 的只读权限。只有用户确认过分时记录的调用包可以读取，旧授权保持原范围。取消申请保留原授权。

```kotlin
val key = "com.codezyu.band.health.TIMELINE"
val args = Bundle().apply {
    putBoolean(key, true)
    putLong("from_s", 0L)
    putLong("until_s", Instant.now().epochSecond + 1)
}
contentResolver.query(uri, null, args, null)?.use { cursor ->
    if (!cursor.extras.getBoolean(key)) return@use
    while (cursor.moveToNext()) {
        // Read t, metric, v, source and phase.
    }
}
```

查询使用 Unix 秒，包含 `from_s`，不含 `until_s`。起点为 0 时包含此前的全部历史。按 t 升序输出，允许零行。睡眠按开始时间选取，计算跨夜睡眠时也应读取前一天。旧版 Band 可能返回单日摘要，调用方必须检查 extras 标志后再导入。未取得分时授权时处理 SecurityException。

| 列 | 普通健康点 | 睡眠阶段 |
|---|---|---|
| t | 采样时间，秒 | 开始时间，秒 |
| metric | 下列原始键 | stage |
| v | 原始数值 | 结束时间，秒 |
| source | null | 0 粗略睡眠、1 普通分期、2 科学睡眠 |
| phase | null | 0 未知、1 浅睡、2 REM、3 深睡、4 清醒、5 午睡 |

- `steps` 是分时步数，`distance` 是分时米数，`energy` 是分时热量，单位为卡。保留原始值，按日相加后仅换算一次。123456 卡对应 123 整千卡。
- `total_steps` 和 `total_distance` 是读取当时的当日累计快照，不能把多次快照相加。`total_energy` 保留 07/03 指令的原始字段值，计量单位未确认，不能直接作为千卡使用或与分时数值比较。
- `hr`、`rest` 为次/分，`spo2` 为百分数，`hrv` 为毫秒，`stress` 和 `score` 分别为压力值和睡眠评分。

Cursor 的 extras 携带布尔标志、`last_sync_ms` 和 `last_activity_check_ms`。两个时间均为 Unix 毫秒，未知时为 0。前者记录基础活动和睡眠同步完成时间，后者记录收齐活动页的查询截止时间。两者都不能代替各项采样时间。

## 日序更新和撤销

仅当日序获准读取分时记录并持有 URI 读权限时，Band 在本机向 `content://com.codezyu.dayplan.band` 发送不含健康数据的调用。同步提交后使用 `changed`，恢复备份后使用 `replaced`，撤权后使用 `revoked`。接收方应校验调用包，恢复时替换本地副本，撤权时停止读取。通知失败不影响 Band 保存数据。

「设备 → 数据管理 → 撤销全部读取授权」清除各接收应用的摘要、采样时间和分时授权。接收方已复制的记录由接收方管理。查询不触发蓝牙同步或联网，不提供数据库文件、蓝牙地址、位置、密钥或通知内容。
