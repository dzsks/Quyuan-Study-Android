package cn.study.quyuan;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** One pending action per kind. A claimed action is never automatically retried. */
final class Plans {
    private Plans() {}
    static final String OPEN_TASKS = "cn.study.quyuan.OPEN_TASKS";
    private static final String[] KINDS = {"book", "in", "out"};
    private static final long MAX_DELAY = 90_000L;
    private static final String CHANNEL = "study_plans";
    private static final String EXPIRED = "已错过时间，未执行";
    private static final String UNCERTAIN = "执行中断，请先核对学校记录";
    private static final String LOGIN_REQUIRED = "学校登录已失效，请重新登录并核对预约。任务不会自动重试。";
    private static final Map<String, JSONObject> active = new HashMap<>();
    private static final Pattern PRIVATE = Pattern.compile(
        "(?i)\"(?:token|password|username|authorization|cookie|ticket|secret|pass)\"\\s*:");

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("one_time_plans", Context.MODE_PRIVATE);
    }

    private static int number(String kind) {
        for (int i = 0; i < KINDS.length; i++) if (KINDS[i].equals(kind)) return 750 + i;
        throw new IllegalArgumentException("任务类型无效");
    }

    static boolean exact(Context c) {
        return Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    static boolean notifications(Context c) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return manager.areNotificationsEnabled() &&
                (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    // New identity on every schedule prevents a delayed alarm from running a replacement.
    private static PendingIntent alarm(Context c, String key) {
        Intent target = new Intent(c, PlanReceiver.class)
                .setAction(PlanReceiver.FIRE).setData(Uri.parse("studyplan://alarm/" + key));
        return PendingIntent.getBroadcast(c, 0, target, PendingIntent.FLAG_IMMUTABLE);
    }

    private static void arm(Context c, JSONObject p) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent operation = alarm(c, p.optString("key"));
        long at = p.optLong("at");
        if (exact(c)) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation);
                return;
            } catch (SecurityException revoked) {
                // The user may have revoked special access since canScheduleExactAlarms().
            }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation);
    }

    static synchronized List<JSONObject> pending(Context c) {
        List<JSONObject> result = new ArrayList<>();
        for (String kind : KINDS) {
            String raw = prefs(c).getString(kind, null);
            if (raw == null) continue;
            try {
                JSONObject p = new JSONObject(raw);
                if (kind.equals(p.optString("kind")) && !p.optString("key").isEmpty()) result.add(p);
            } catch (JSONException ignored) { /* Never guess the target of a corrupt task. */ }
        }
        result.sort(Comparator.comparingLong(p -> p.optLong("at")));
        return result;
    }

    static synchronized void schedule(Context c, JSONObject plan) throws Exception {
        requireActive(c, plan);
        String raw = plan.toString();
        if (raw == null || PRIVATE.matcher(raw).find()) throw new Exception("任务不能保存登录资料");
        JSONObject p = new JSONObject(raw);
        String kind = p.optString("kind");
        number(kind);
        if (p.optLong("at") <= System.currentTimeMillis()) throw new Exception("请选择未来的时间");
        if (p.optString("title").trim().isEmpty()) throw new Exception("缺少任务说明");
        if (active.containsKey(kind) || prefs(c).contains(kind))
            throw new Exception("已有同类任务，请先取消原任务或等待它结束");
        p.put("key", UUID.randomUUID().toString());
        if (!prefs(c).edit().putString(kind, p.toString()).commit()) {
            prefs(c).edit().remove(kind).apply();
            throw new Exception("任务保存失败，请检查手机存储空间");
        }
        try {
            arm(c, p);
        } catch (RuntimeException failure) {
            prefs(c).edit().remove(kind).apply();
            throw new Exception("无法设置闹钟，请检查系统权限");
        }
    }

    static synchronized void restore(Context c) { restore(c, false); }

    static synchronized void restore(Context c, boolean rebooted) {
        for (JSONObject p : pending(c)) {
            long late = System.currentTimeMillis() - p.optLong("at");
            if (late > MAX_DELAY || (rebooted && late >= 0)) {
                finish(c, p, EXPIRED);
            } else if (late < 0) rearm(c, p);
        }
    }

    private static void rearm(Context c, JSONObject p) {
        try { arm(c, p); }
        catch (RuntimeException failure) { finish(c, p, "闹钟恢复失败，请重新设置"); }
    }

    private static void disarm(Context c, JSONObject p) {
        // The stored task key was invalidated first. Cleanup must not mask a successful action.
        try { c.getSystemService(AlarmManager.class).cancel(alarm(c, p.optString("key"))); }
        catch (RuntimeException ignored) { }
        try { c.getSystemService(JobScheduler.class).cancel(number(p.optString("kind"))); }
        catch (RuntimeException ignored) { }
    }

    static synchronized void cancel(Context c, String key) {
        for (JSONObject p : pending(c)) if (p.optString("key").equals(key)) {
            prefs(c).edit().remove(p.optString("kind")).apply();
            disarm(c, p);
        }
    }

    // Called only after a confirmed school-side cancellation, under the submission lock.
    static synchronized void reservationCancelled(Context c, JSONObject reservation) {
        if (!Session.revision(c).equals(reservation.optString("revision"))) return;
        List<JSONObject> candidates = pending(c);
        candidates.addAll(active.values());
        for (JSONObject item : candidates) {
            String kind = item.optString("kind");
            if (!"in".equals(kind) && !"out".equals(kind)) continue;
            if (!reservation.optString("revision").equals(item.optString("revision")) ||
                    !reservation.optString("id").equals(item.optString("id")) ||
                    !reservation.optString("day").equals(item.optString("day")) ||
                    !reservation.optString("room").equals(item.optString("room")) ||
                    !reservation.optString("no").equals(item.optString("no"))) continue;
            if (active.get(kind)==item) {
                finish(c,item,"预约已取消，已停止任务");
                disarm(c,item);
            } else cancel(c,item.optString("key"));
        }
    }

    static synchronized void clear(Context c) {
        List<JSONObject> toCancel = pending(c);
        toCancel.addAll(active.values());
        active.clear();
        prefs(c).edit().clear().apply();
        for (JSONObject p : toCancel) disarm(c, p);
        for (String kind : KINDS) {
            try { c.getSystemService(NotificationManager.class).cancel(number(kind)); }
            catch (RuntimeException ignored) { }
        }
    }

    static synchronized List<String> history(Context c) {
        List<String> result = new ArrayList<>();
        for (String kind : KINDS) {
            String label = prefs(c).getString("run_" + kind, null);
            if (label != null) result.add(label + (active.containsKey(kind) ? "执行中" : UNCERTAIN));
        }
        try {
            JSONArray log = new JSONArray(prefs(c).getString("log", "[]"));
            for (int i = 0; i < log.length(); i++) result.add(log.optString(i));
        } catch (JSONException ignored) {}
        return result;
    }

    private static String safe(String text) {
        if (text == null || text.trim().isEmpty()) return "结果未知，请核对学校记录";
        if (text.matches("(?is).*(?:https?://|token|bearer|cookie|password|ticket=|[A-Za-z0-9._-]{26,}).*"))
            return "无法确认结果，请核对学校记录";
        return text.substring(0, Math.min(text.length(), 120)).replaceAll("[\\p{Cntrl}]", " ").trim();
    }

    private static String prefix(JSONObject p) {
        String stamp = ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"));
        return stamp + "  " + safe(p.optString("title")) + " · ";
    }

    private static void finish(Context c, JSONObject p, String message) {
        String kind = p.optString("kind");
        active.remove(kind);
        JSONArray log = new JSONArray().put(prefix(p) + safe(message));
        try {
            JSONArray prev = new JSONArray(prefs(c).getString("log", "[]"));
            for (int i = 0; i < Math.min(prev.length(), 19); i++) log.put(prev.optString(i));
        } catch (JSONException ignored) {}
        prefs(c).edit().remove(kind).remove("run_" + kind).putString("log", log.toString()).apply();
        try {
            if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) return;
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "定时任务结果", NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class)
                    .setAction(OPEN_TASKS)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
            nm.notify(number(kind), new Notification.Builder(c, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(LOGIN_REQUIRED.equals(message) ? "登录失效 · " + safe(p.optString("title")) : safe(p.optString("title")))
                    .setContentText(safe(message)).setStyle(new Notification.BigTextStyle().bigText(safe(message)))
                    .setContentIntent(open).setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build());
        } catch (RuntimeException ignored) { /* A disabled channel must not trigger a retry. */ }
    }

    private static JSONObject due(Context c, String key) {
        for (JSONObject p : pending(c)) if (p.optString("key").equals(key)) {
            long late = System.currentTimeMillis() - p.optLong("at");
            if (late > MAX_DELAY) finish(c, p, EXPIRED);
            else if (late < 0) rearm(c, p);
            else return p;
        }
        return null;
    }

    static synchronized void fire(Context c, String key) {
        JSONObject p = due(c, key);
        if (p == null) return;
        try {
            if (PlanReceiver.enqueue(c, number(p.optString("kind")), key)) return;
        } catch (RuntimeException ignored) {}
        finish(c, p, "系统未能启动后台任务，请核对后台运行权限");
    }

    // Commit removal before network I/O. A process death leaves an uncertainty notice, never a replay.
    private static synchronized JSONObject claim(Context c, String key) {
        JSONObject p = due(c, key);
        if (p == null) return null;
        String kind = p.optString("kind");
        if (!prefs(c).edit().remove(kind).putString("run_" + kind, prefix(p)).commit()) {
            finish(c, p, "未能保存执行状态，已停止");
            return null;
        }
        active.put(kind, p);
        return p;
    }

    static synchronized void requireActive(Context c, JSONObject p) throws Exception {
        if (!p.optString("revision").equals(Session.revision(c)))
            throw new Exception("登录账号已变化，请重新选择。");
        if (!p.has("key")) return;  // Direct user action.
        if (p != active.get(p.optString("kind"))) throw new Exception("任务已停止");
        long late = System.currentTimeMillis() - p.optLong("at");
        if (late < 0 || late > MAX_DELAY) throw new Exception(EXPIRED);
    }

    static void run(Context c, String key) {
        String revision = Session.revision(c);
        JSONObject p = claim(c, key);
        if (p == null) return;
        String result;
        try {
            requireActive(c, p);
            result = Actions.execute(c, p);
        } catch (Library.Expired expired) {
            Session.expire(c, revision);
            result = LOGIN_REQUIRED;
        } catch (Exception e) {
            result = safe(e.getMessage());
        }
        synchronized (Plans.class) {
            if (active.get(p.optString("kind")) == p) finish(c, p, result);
        }
    }

    static synchronized void stopped(Context c, String key) {
        for (JSONObject p : pending(c)) if (p.optString("key").equals(key)) {
            finish(c, p, "系统停止了后台任务，未执行");
            return;
        }
        for (JSONObject p : active.values()) if (p.optString("key").equals(key)) {
            finish(c, p, UNCERTAIN);
            return;
        }
    }
}
