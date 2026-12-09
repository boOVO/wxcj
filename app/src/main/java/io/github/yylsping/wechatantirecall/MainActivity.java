package io.github.yylsping.wechatantirecall;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Minimal status screen; opens from the LSPosed module list. */
public final class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.rgb(245, 245, 245));

        TextView title = new TextView(this);
        title.setText("微信防撤回");
        title.setTextSize(26);
        title.setTextColor(Color.rgb(7, 193, 96));
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView body = new TextView(this);
        body.setTextSize(16);
        body.setTextColor(Color.DKGRAY);
        body.setLineSpacing(0, 1.35f);
        body.setMovementMethod(new ScrollingMovementMethod());
        body.setText(buildStatus());
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bodyParams.topMargin = pad;
        root.addView(body, bodyParams);

        setContentView(root);
    }

    private String buildStatus() {
        String installed;
        String supportStatus;
        try {
            PackageInfo info = getPackageManager().getPackageInfo("com.tencent.mm", 0);
            long versionCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
            installed = info.versionName + " (" + versionCode + ")";
            supportStatus = SupportedVersions.find(info.versionName, versionCode) != null
                    ? "已适配" : "未适配，模块不会生效";
        } catch (PackageManager.NameNotFoundException e) {
            installed = "未安装";
            supportStatus = "未安装";
        }
        return "适配版本：" + SupportedVersions.summary() + "\n"
                + "当前微信：" + installed + "（" + supportStatus + "）\n\n"
                + "启用：\n"
                + "1. LSPosed 中启用本模块；\n"
                + "2. 作用域只勾选微信；\n"
                + "3. 强制停止微信后重新打开。\n\n"
                + "效果：\n"
                + "• 对方撤回时保留原消息，并插入“xxx 尝试撤回一条消息”；\n"
                + "• 自己撤回仍走微信原生流程，可重新编辑。";
    }
}
