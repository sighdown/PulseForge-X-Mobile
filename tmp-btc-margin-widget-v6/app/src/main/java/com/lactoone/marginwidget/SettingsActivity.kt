package com.lactoone.marginwidget

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
        }

        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(0xFF000000.toInt())
        }
        val title = TextView(this).apply {
            text = "BTC / Margin Widget"
            setTextColor(0xFFFFD400.toInt())
            textSize = 24f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val info = TextView(this).apply {
            text = "읽기 전용 HMAC API Key / Secret을 입력하세요.\n" +
                "화면이 켜지거나 위젯을 누르면 시세와 잔액을 갱신합니다.\n" +
                "화면이 꺼지면 조회를 중지합니다.\n" +
                "홈 화면 1×1: 위 흰색 BTCUSDT Perp / 아래 샛노란 Margin Balance\n" +
                "둘 다 1의 자리까지 표시됩니다."
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            setPadding(0, pad / 2, 0, pad)
        }
        val intervalLabel = TextView(this).apply {
            text = "화면 켜짐 갱신주기"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
        }
        val intervals = RefreshPreferences.intervals
        val interval = Spinner(this).apply {
            id = View.generateViewId()
            intervalLabel.labelFor = id
            adapter = object : ArrayAdapter<String>(
                this@SettingsActivity, android.R.layout.simple_spinner_item, intervals.map(RefreshPreferences::label)
            ) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    (super.getView(position, convertView, parent) as TextView).apply {
                        setTextColor(0xFFFFFFFF.toInt())
                    }
            }.apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(intervals.indexOf(RefreshPreferences.seconds(this@SettingsActivity)))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit

                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val activity = this@SettingsActivity
                    val seconds = intervals[position]
                    if (seconds == RefreshPreferences.seconds(activity)) return
                    RefreshPreferences.preferences(activity).edit()
                        .putInt(RefreshPreferences.INTERVAL_KEY, seconds).apply()
                    if (MarginWidgetProvider.hasWidgets(activity)) RealtimeUpdateService.start(activity)
                }
            }
        }
        val key = EditText(this).apply {
            hint = "API Key"
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF888888.toInt())
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        val secret = EditText(this).apply {
            hint = "API Secret"
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF888888.toInt())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val save = Button(this).apply { text = "저장하고 자동 갱신 시작" }
        val status = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, pad, 0, 0)
        }
        SecureStore.load(this)?.let { key.setText(it.first); secret.setText(it.second) }

        save.setOnClickListener {
            val k = key.text.toString().trim()
            val s = secret.text.toString().trim()
            if (k.isBlank() || s.isBlank()) {
                status.text = "API Key와 Secret을 입력하세요."
            } else {
                SecureStore.save(this, k, s)
                status.text = if (RealtimeUpdateService.start(this, RealtimeUpdateService.ACTION_CREDENTIALS_CHANGED)) {
                    "저장 완료. 홈 화면 위젯에서 시세와 잔액을 확인하세요."
                } else {
                    "저장 완료. 홈 화면 위젯을 눌러 갱신을 시작하세요."
                }
            }
        }
        root.addView(title)
        root.addView(info)
        root.addView(intervalLabel)
        root.addView(interval)
        root.addView(key)
        root.addView(secret)
        root.addView(save)
        root.addView(status)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            addView(root)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(scroll)
        if (MarginWidgetProvider.hasWidgets(this)) RealtimeUpdateService.start(this)
    }
}
