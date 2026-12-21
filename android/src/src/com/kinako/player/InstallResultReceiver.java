package com.kinako.player;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/**
 * PackageInstaller セッションの結果を受け取る。
 * ユーザー確認が必要なときは、システムの確認画面を開く。
 */
public class InstallResultReceiver extends BroadcastReceiver {

    static final String ACTION = "com.kinako.player.INSTALL_RESULT";

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm;
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT,
                            Intent.class);
                } else {
                    @SuppressWarnings("deprecation")
                    Intent legacy = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    confirm = legacy;
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(confirm);
                } else {
                    showFailure(context);
                }
            } else if (status == PackageInstaller.STATUS_SUCCESS) {
                Toast.makeText(context, "更新が完了しました",
                        Toast.LENGTH_LONG).show();
            } else {
                showFailure(context);
            }
        } catch (Throwable ignored) {
            showFailure(context);
        }
    }

    private void showFailure(Context context) {
        try {
            Toast.makeText(context, "更新に失敗しました",
                    Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }
}
