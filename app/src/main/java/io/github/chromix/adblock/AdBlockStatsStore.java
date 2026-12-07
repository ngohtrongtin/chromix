// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** Local lifetime statistics, separate from settings backups and the disposable rule cache. */
public final class AdBlockStatsStore extends SQLiteOpenHelper implements AdBlockCounts.Store {
    public AdBlockStatsStore(Context context) { this(context, "chrome_adblock_stats.db"); }
    public AdBlockStatsStore(Context context, String name) {
        super(context.getApplicationContext() == null ? context : context.getApplicationContext(), name, null, 1);
    }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE totals (id INTEGER PRIMARY KEY CHECK(id = 1), blocked INTEGER NOT NULL CHECK(blocked >= 0))");
        db.execSQL("INSERT INTO totals (id, blocked) VALUES (1, 0)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int before, int after) {
        throw new IllegalStateException("Unsupported statistics database version");
    }
    @Override public long add(long delta) {
        if (delta < 0) throw new IllegalArgumentException("Negative blocked count");
        SQLiteDatabase db = getWritableDatabase();
        if (delta == 0) return read(db);
        db.beginTransaction();
        long total;
        try {
            // Increment the stored value rather than overwriting it with a process-local snapshot.
            db.execSQL("UPDATE totals SET blocked = MIN(blocked, 9223372036854775807 - ?) + ? WHERE id = 1",
                    new Object[]{delta, delta});
            total = read(db);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        return total;
    }
    private static long read(SQLiteDatabase db) {
        try (Cursor cursor = db.rawQuery("SELECT blocked FROM totals WHERE id = 1", null)) {
            if (!cursor.moveToFirst()) throw new IllegalStateException("拦截统计记录缺失");
            return cursor.getLong(0);
        }
    }
}
