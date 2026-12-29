package com.github.tvbox.osc.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.data.AppDataManager;
import com.github.tvbox.osc.ui.adapter.BackupAdapter;
import com.github.tvbox.osc.util.FileUtils;
import com.hjq.permissions.OnPermissionCallback;
import com.hjq.permissions.Permission;
import com.hjq.permissions.XXPermissions;
import com.owen.tvrecyclerview.widget.TvRecyclerView;

import org.jetbrains.annotations.NotNull;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import com.github.tvbox.osc.util.ToastUtil;

public class BackupDialog extends BaseDialog {
    private static final java.util.concurrent.ExecutorService IO_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "ponyo-backup-io");
                t.setDaemon(true);
                return t;
            });
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private volatile boolean dismissed = false;

    public BackupDialog(@NonNull @NotNull Context context) {
        super(context);
        setContentView(R.layout.dialog_backup);
        TvRecyclerView tvRecyclerView = ((TvRecyclerView) findViewById(R.id.list));
        BackupAdapter adapter = new BackupAdapter();
        tvRecyclerView.setAdapter(adapter);
        adapter.setNewData(allBackup());
        adapter.setOnItemChildClickListener(new BaseQuickAdapter.OnItemChildClickListener() {
            @Override
            public void onItemChildClick(BaseQuickAdapter adapter, View view, int position) {
                if (view.getId() == R.id.tvName) {
                    final String item = (String) adapter.getItem(position);
                    IO_EXECUTOR.execute(() -> restore(item));
                }
                else if (view.getId() == R.id.tvDel) {
                    final String item = (String) adapter.getItem(position);
                    IO_EXECUTOR.execute(() -> {
                        delete(item);
                        List<String> updated = allBackup();
                        uiHandler.post(() -> {
                            if (!dismissed) adapter.setNewData(updated);
                        });
                    });
                }
            }
        });
        findViewById(R.id.backupNow).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                IO_EXECUTOR.execute(() -> {
                    backup();
                    List<String> updated = allBackup();
                    uiHandler.post(() -> {
                        if (!dismissed) adapter.setNewData(updated);
                    });
                });
            }
        });
        findViewById(R.id.storagePermission).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String[] perms = com.github.tvbox.osc.util.StoragePermissionHelper.getMediaReadPermissions();
                if (XXPermissions.isGranted(getContext(), perms)) {
                    ToastUtil.info(getContext(), "已获得存储权限");
                } else {
                    XXPermissions.with(getContext())
                            .permission(perms)
                            .request(new OnPermissionCallback() {
                                @Override
                                public void onGranted(List<String> permissions, boolean all) {
                                    if (all) {
                                        adapter.setNewData(allBackup());
                                        ToastUtil.info(getContext(), "已获得存储权限");
                                    }
                                }

                                @Override
                                public void onDenied(List<String> permissions, boolean never) {
                                    if (never) {
                                        ToastUtil.error(getContext(), "获取存储权限失败,请在系统设置中开启");
                                        Activity host = resolveActivity(getContext());
                                        if (host != null) {
                                            XXPermissions.startPermissionActivity(host, permissions);
                                        }
                                    } else {
                                        ToastUtil.error(getContext(), "获取存储权限失败");
                                    }
                                }
                            });
                }
            }
        });
    }

    private File getBackupRootDir() {
        File legacy = new File(Environment.getExternalStorageDirectory(), "tvbox_backup");
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            if (legacy.exists() && legacy.canWrite()) {
                return legacy;
            }
            File scoped = App.getInstance().getExternalFilesDir("tvbox_backup");
            if (scoped != null) {
                return scoped;
            }
        }
        return legacy;
    }

    List<String> allBackup() {
        ArrayList<String> result = new ArrayList<>();
        try {
            File file = getBackupRootDir();
            if (!file.exists()) {
                return result;
            }
            File[] list = file.listFiles();
            if (list == null || list.length == 0) {
                return result;
            }
            Arrays.sort(list, new Comparator<File>() {
                @Override
                public int compare(File o1, File o2) {
                    if (o1.isDirectory() && o2.isFile()) return -1;
                    return o1.isFile() && o2.isDirectory() ? 1 : o2.getName().compareTo(o1.getName());
                }
            });
            for (File f : list) {
                if (result.size() > 10) {
                    FileUtils.recursiveDelete(f);
                    continue;
                }
                if (f.isDirectory()) {
                    result.add(f.getName());
                }
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return result;
    }

    void restore(String dir) {
        try {
            File backup = new File(getBackupRootDir(), dir);
            if (backup.exists()) {
                File db = new File(backup, "sqlite");
                if (AppDataManager.restore(db)) {
                    byte[] data = FileUtils.readSimple(new File(backup, "hawk"));
                    if (data != null) {
                        String hawkJson = new String(data, "UTF-8");
                        JSONObject jsonObject = new JSONObject(hawkJson);
                        Iterator<String> it = jsonObject.keys();
                        SharedPreferences.Editor hawkEditor = App.getInstance().getSharedPreferences("Hawk2", Context.MODE_PRIVATE).edit();
                        SharedPreferences.Editor cipherEditor = App.getInstance().getSharedPreferences("crypto.KEY_256", Context.MODE_PRIVATE).edit();
                        while (it.hasNext()) {
                            String key = it.next();
                            String value = jsonObject.getString(key);
                            if (key.equals("cipher_key")) {
                                cipherEditor.putString(key, value);
                            } else {
                                hawkEditor.putString(key, value);
                            }
                        }
                        cipherEditor.commit();
                        hawkEditor.commit();
                        uiHandler.post(() -> {
                            if (dismissed) return;
                            ToastUtil.info(getContext(), "恢复成功,即将自动重启应用!");
                            uiHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (!dismissed && isShowing()) {
                                        restartApp();
                                    }
                                }
                            }, 3000);
                        });
                    } else {
                        uiHandler.post(() -> {
                            if (!dismissed) ToastUtil.error(getContext(), "Hawk恢复失败!");
                        });
                    }
                } else {
                    uiHandler.post(() -> {
                        if (!dismissed) ToastUtil.error(getContext(), "DB文件恢复失败!");
                    });
                }
            }
        } catch (Throwable e) {
            e.printStackTrace();
            uiHandler.post(() -> {
                if (!dismissed) ToastUtil.error(getContext(), "恢复失败!");
            });
        }
    }
    @Override
    public void dismiss() {
        dismissed = true;
        uiHandler.removeCallbacksAndMessages(null);
        super.dismiss();
    }

    private void restartApp() {
        Context context = getContext();
        if (context != null) {
            Intent i = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                context.startActivity(i);
                System.exit(0);
            }
        }
    }
    void backup() {
        try {
            File file = getBackupRootDir();
            if (!file.exists())
                file.mkdirs();
            Date now = new Date();
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd-HHmmss");
            File backup = new File(file, f.format(now));
            backup.mkdirs();
            File db = new File(backup, "sqlite");
            if (AppDataManager.backup(db)) {
                SharedPreferences sharedPreferences = App.getInstance().getSharedPreferences("Hawk2", Context.MODE_PRIVATE);
                JSONObject jsonObject = new JSONObject();
                for (String key : sharedPreferences.getAll().keySet()) {
                    jsonObject.put(key, sharedPreferences.getString(key, ""));
                }
                sharedPreferences = App.getInstance().getSharedPreferences("crypto.KEY_256", Context.MODE_PRIVATE);
                for (String key : sharedPreferences.getAll().keySet()) {
                    jsonObject.put(key, sharedPreferences.getString(key, ""));
                }
                if (!FileUtils.writeSimple(jsonObject.toString().getBytes("UTF-8"), new File(backup, "hawk"))) {
                    backup.delete();
                    uiHandler.post(() -> {
                        if (!dismissed) ToastUtil.error(getContext(), "备份Hawk失败!");
                    });
                } else {
                    uiHandler.post(() -> {
                        if (!dismissed) ToastUtil.info(getContext(), "备份成功!");
                    });
                }
            } else {
                backup.delete();
                uiHandler.post(() -> {
                    if (!dismissed) ToastUtil.error(getContext(), "DB文件不存在!");
                });
            }
        } catch (Throwable e) {
            e.printStackTrace();
            uiHandler.post(() -> {
                if (!dismissed) ToastUtil.error(getContext(), "备份失败!");
            });
        }
    }

    void delete(String dir) {
        try {
            File backup = new File(getBackupRootDir(), dir);
            FileUtils.recursiveDelete(backup);
            uiHandler.post(() -> {
                if (!dismissed) ToastUtil.info(getContext(), "删除成功!");
            });
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }
}