package id.harness.hcbridge

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/**
 * Health Connect 要求的「权限用途说明」入口：
 * 必须有一个 activity 声明 android.intent.action.VIEW_PERMISSION_USAGE
 * + category android.intent.category.HEALTH_PERMISSIONS，
 * 否则 HC 会认为「Incorrect health permission state」而拒绝所有读取。
 */
class RationaleActivity : Activity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        AppLanguage.restore(newBase)
        super.attachBaseContext(AppLanguage.localizedContext(newBase))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val tv = TextView(this)
        tv.setPadding(40, 120, 40, 40)
        tv.textSize = 15f
        tv.text = AppLanguage.t(
            "Health Bridge 从小米健康云同步健康数据，并读取、写入 Android Health Connect。桥接及诊断在本机运行，不导出或上传健康记录到其他服务器。",
            "Health Bridge syncs Xiaomi health cloud data and reads/writes Android Health Connect. Bridging and diagnostics run locally; health records are not exported or uploaded to other servers."
        )
        setContentView(tv)
    }
}
