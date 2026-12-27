package com.tsang.cameratoolkit;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;

public class MainActivity extends Activity {

    public static final String PREFS = "settings";
    public static final String KEY_HDR_OFF = "hdr_off_on_start";
    public static final String KEY_JPEG_QUALITY = "jpeg_quality";
    public static final boolean DEF_HDR_OFF = true;
    public static final int DEF_JPEG_QUALITY = 90;
    public static final int[] QUALITY_OPTIONS = {60, 70, 80, 90, 100};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        final SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean hdrOff = prefs.getBoolean(KEY_HDR_OFF, DEF_HDR_OFF);
        int quality = prefs.getInt(KEY_JPEG_QUALITY, DEF_JPEG_QUALITY);

        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("ColorOS 相机工具箱");
        title.setTextSize(22);
        root.addView(title);

        Switch hdrSwitch = new Switch(this);
        hdrSwitch.setText("启动相机时关闭自动 HDR");
        hdrSwitch.setChecked(hdrOff);
        hdrSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(KEY_HDR_OFF, isChecked).apply());
        root.addView(hdrSwitch);

        TextView qTitle = new TextView(this);
        qTitle.setText("拍照 JPEG 图片质量");
        qTitle.setPadding(0, pad, 0, 0);
        root.addView(qTitle);

        RadioGroup group = new RadioGroup(this);
        for (int q : QUALITY_OPTIONS) {
            RadioButton rb = new RadioButton(this);
            rb.setId(1000 + q);
            rb.setText(String.valueOf(q));
            rb.setChecked(q == quality);
            group.addView(rb);
        }
        group.setOnCheckedChangeListener((g, checkedId) -> {
            int q = checkedId - 1000;
            if (q >= 1 && q <= 100) {
                prefs.edit().putInt(KEY_JPEG_QUALITY, q).apply();
            }
        });
        root.addView(group);

        TextView note = new TextView(this);
        note.setText("修改后下次启动相机生效。\n仅适配 ColorOS 16 相机 6.020.951（OnePlus Ace 5），其他版本找不到 hook 点会自动跳过，不影响相机正常使用。");
        note.setPadding(0, pad, 0, 0);
        root.addView(note);

        setContentView(root);
    }
}
