package com.lcs.wxstatus;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * 只做一件事：接收微信进程（被 hook）发来的心跳 ping，并把时间写入本应用的 SharedPreferences。
 * 主页读取该时间判断模块是否真正在微信里生效；取消挂载/禁用模块后不再有 ping，状态自然变回“未生效”。
 */
public class AliveProvider extends ContentProvider {

    public static final String AUTHORITY = "com.lcs.wxstatus.alive";
    public static final String KEY_LAST_PING = "last_ping";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if ("ping".equals(method) && getContext() != null) {
            getContext().getSharedPreferences("state", 0)
                    .edit()
                    .putLong(KEY_LAST_PING, System.currentTimeMillis())
                    .apply();
            Bundle b = new Bundle();
            b.putBoolean("ok", true);
            return b;
        }
        return super.call(method, arg, extras);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
