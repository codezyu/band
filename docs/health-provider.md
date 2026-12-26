# Band 本地只读接口 v1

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

不向接收方暴露蓝牙地址、密钥、逐分钟心率或导出文件。查询不触发蓝牙与联网。
