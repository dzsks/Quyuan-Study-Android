package cn.study.quyuan;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static java.nio.charset.StandardCharsets.UTF_8;

/** QFNULibraryBook Android adapter. All calls are blocking and must run off the UI thread. */
final class Library {
    private Library() {}

    private static final String HOST = "http://libyy.qfnu.edu.cn";
    private static final String UNKNOWN = "提交结果未确认，请先核对学校预约记录。此次不会自动重试。";
    private static final String BAD_READ = "学校返回的数据无法识别，请稍后刷新或在官方系统查看。";
    private static final Pattern DATE = Pattern.compile(
            "(?<![0-9])(20[0-9]{2})[-/.年]([0-9]{1,2})[-/.月]([0-9]{1,2})(?![0-9])");

    static final class Expired extends Exception {
        Expired() { super("登录已失效，请重新在学校页面登录。"); }
    }

    static final class Seat {
        final String id, no, segment;
        Seat(String id, String no, String segment) {
            this.id = id;
            this.no = no;
            this.segment = segment;
        }
    }

    static final class Record {
        final String id, day, room, no, status;
        Record(String id, String day, String room, String no, String status) {
            this.id = id;
            this.day = day;
            this.room = room;
            this.no = no;
            this.status = status;
        }
    }

    private static String field(JSONObject object, String... keys) {
        for (String key : keys) {
            Object value = object.opt(key);
            if (value instanceof String || value instanceof Number) {
                String text = value.toString().trim();
                if (!text.isEmpty() && !"null".equalsIgnoreCase(text)) return text;
            }
        }
        return "";
    }

    /** Never infer the reservation date from the date the booking was created. */
    private static String recordDate(JSONObject record) {
        for (String key : new String[]{"day", "date", "timeDate", "useDate", "seatDate",
                "reservationDate", "timeStr", "dateTime", "startTime", "start_time"}) {
            Matcher match = DATE.matcher(field(record, key));
            if (match.find()) {
                try {
                    return LocalDate.of(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)),
                            Integer.parseInt(match.group(3))).toString();
                } catch (DateTimeException invalid) {
                    return "";
                }
            }
        }
        return "";
    }

    static List<Record> records(String token) throws Exception {
        JSONObject result = post(token, "Member/seat",
                new JSONObject().put("page", 1).put("limit", 100), false);
        JSONObject page = result.optJSONObject("data");
        JSONArray rows = (page == null ? result : page).optJSONArray("data");
        if (rows == null) throw new Exception(BAD_READ);
        List<Record> records = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) throw new Exception(BAD_READ);
            records.add(new Record(field(row, "id"), recordDate(row),
                    field(row, "nameMerge", "area_name", "areaName"),
                    field(row, "name", "no", "seatNo"), field(row, "statusName", "status_name")));
        }
        return records;
    }

    private static JSONObject period(JSONArray dates, String day) throws Exception {
        if (dates == null) throw new Exception(BAD_READ);
        for (int i = 0; i < dates.length(); i++) {
            JSONObject date = dates.optJSONObject(i);
            if (date == null || !day.equals(field(date, "day"))) continue;
            JSONArray times = date.optJSONArray("times");
            if (times == null) continue;
            for (int j = 0; j < times.length(); j++) {
                JSONObject time = times.optJSONObject(j);
                if (time != null && !field(time, "id").isEmpty()
                        && (!time.has("status") || "1".equals(field(time, "status")))) return time;
            }
        }
        throw new Exception("学校未提供这一天可用的预约时段，请换日期或稍后再查。");
    }

    static List<Seat> seats(String token, String area, String day) throws Exception {
        if (area == null || !area.matches("[0-9]{1,8}") || day == null || day.isEmpty()) {
            throw new Exception("请先选择自习室和日期。");
        }
        int build = Integer.parseInt(area);
        JSONObject dates = post(token, "Seat/date", new JSONObject().put("build_id", build), false);
        JSONObject time = period(dates.optJSONArray("data"), day);
        String start = field(time, "start", "startTime");
        String end = field(time, "end", "endTime");
        JSONObject request = new JSONObject().put("area", build).put("day", day)
                .put("segment", time.get("id")).put("startTime", start.isEmpty() ? "08:00" : start)
                .put("endTime", end.isEmpty() ? "22:00" : end);
        JSONArray rows = post(token, "Seat/seat", request, false).optJSONArray("data");
        if (rows == null) throw new Exception(BAD_READ);
        List<Seat> seats = new ArrayList<>();
        Set<String> used = new HashSet<>();
        boolean hasStatus = false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String room = field(row, "area");
            if (!room.isEmpty() && !area.equals(room)) continue;
            String status = field(row, "status_name", "statusName");
            if (!status.isEmpty()) hasStatus = true;
            if (!"空闲".equals(status)) continue;
            String id = field(row, "id");
            String no = field(row, "no", "name");
            if (!id.isEmpty() && !no.isEmpty() && used.add(id)) {
                seats.add(new Seat(id, no, field(time, "id")));
            }
        }
        if (!hasStatus && rows.length() > 0) throw new Exception(BAD_READ);
        return seats;
    }

    // Wire compatibility with py/get_info.py and py/get_seat_tomorrow_mode_2.py.
    private static String encode(Seat seat, LocalDate today) throws Exception {
        String payload = new JSONObject().put("seat_id", seat.id).put("segment", seat.segment).toString();
        return encodeRequest(payload,today);
    }

    private static String encodeRequest(String payload, LocalDate today) throws Exception {
        String date = today.format(DateTimeFormatter.BASIC_ISO_DATE);
        String key = date + new StringBuilder(date).reverse();
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key.getBytes(UTF_8), "AES"),
                new IvParameterSpec("ZZWBKJ_ZHIHUAWEI".getBytes(UTF_8)));
        return Base64.getEncoder().encodeToString(cipher.doFinal(payload.getBytes(UTF_8)));
    }

    static String book(String token, Seat seat) throws Exception {
        if (seat == null || seat.id == null || seat.id.isEmpty() || seat.segment == null || seat.segment.isEmpty())
            throw new Exception("请重新查询可用座位和时段。");
        String encoded;
        try {
            encoded = encode(seat, LocalDate.now(ZoneId.of("Asia/Shanghai")));
        } catch (Exception failure) {
            throw new Exception("无法生成预约信息，未提交。");
        }
        JSONObject result = post(token, "Seat/confirm", new JSONObject().put("aesjson", encoded), true);
        return outcome(result, "预约成功");
    }

    /** The upstream py/check_in.py protocol acts on the current account, not an individual ID. */
    static String checkIn(String token) throws Exception {
        String encoded;
        try {
            encoded=encodeRequest(new JSONObject().put("method","checkin").toString(),
                    LocalDate.now(ZoneId.of("Asia/Shanghai")));
        } catch(Exception unavailable) {throw new Exception("无法生成签到信息，未提交。");}
        JSONObject result=post(token, "Seat/touch_qr_books",new JSONObject().put("aesjson",encoded),true);
        String msg=field(result,"msg");
        if ("签到成功".equals(msg)) return msg;
        if (msg.contains("不用重复签到") || msg.contains("无需重复签到")) return "已签到，无需再次操作。";
        throw new Exception(rejection(msg,UNKNOWN));
    }

    static String checkOut(String token, String recordId) throws Exception {
        if (recordId == null || recordId.trim().isEmpty()) throw new Exception("缺少预约记录编号，未提交。");
        JSONObject result = post(token, "Space/checkout",
                new JSONObject().put("id", recordId), true);
        return outcome(result, "签退成功");
    }

    private static String outcome(JSONObject result, String success) throws Exception {
        String msg = field(result, "msg");
        if ("1".equals(field(result, "code")) || success.equals(msg)
                || ("签退成功".equals(success) && "完全离开操作成功".equals(msg))) return success;
        throw new Exception(rejection(msg, UNKNOWN));
    }

    // Only show known messages. Unknown responses can contain account or session details.
    private static String rejection(String msg, String fallback) {
        if (msg.matches("开放预约时间[：: ]?[0-9]{1,2}:[0-9]{2}")) return msg;
        if (msg.contains("已存在座位预约") || msg.contains("重复预约")) return "这个时段已有预约，请查看预约记录。";
        if (msg.contains("不可预约") || msg.contains("已被预约")) return "这个座位暂不可预约，请刷新后重新选择。";
        if (msg.contains("预约未生效")) return "该预约尚未生效，请核对到馆时间。";
        if (msg.contains("尚未开放") || msg.contains("未到预约时间")) return "预约暂未开放。";
        if (msg.contains("签到时间")) return "学校未允许本次操作，请核对签到时间。";
        if (msg.contains("验证码") || msg.contains("额外验证")) return "请在学校官方网页完成验证后再核对记录。";
        return fallback;
    }

    private static JSONObject post(String token, String path, JSONObject data, boolean write) throws Exception {
        if (token == null || !token.matches("[a-zA-Z0-9._~-]{1,8192}")) throw new Expired();
        String auth = "bearer" + token;
        byte[] bytes = data.put("authorization", auth).toString().getBytes(UTF_8);
        HttpURLConnection connection = null;
        JSONObject response;
        try {
            connection = (HttpURLConnection) new URL(HOST + "/api/" + path).openConnection();
            connection.setConnectTimeout(7000);
            connection.setReadTimeout(12000);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(bytes.length);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("lang", "zh");
            connection.setRequestProperty("X-Requested-With", "XMLHttpRequest");
            connection.setRequestProperty("Origin", HOST);
            connection.setRequestProperty("Referer", HOST + "/h5/index.html");
            connection.setRequestProperty("Authorization", auth);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(bytes);
            }
            int status = connection.getResponseCode();
            if (status == 401) throw new Expired();
            if (status < 200 || status >= 300) {
                throw new Exception(write ? UNKNOWN : "学校服务响应异常（HTTP " + status + "），请检查网络或重新登录。");
            }
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) != -1) {
                    if (body.size() + n > 4 * 1024 * 1024) throw new IOException();
                    body.write(chunk, 0, n);
                }
                response = new JSONObject(body.toString("UTF-8"));
            }
        } catch (IOException | SecurityException network) {
            throw new Exception(write ? UNKNOWN : "无法连接学校服务，请检查网络后重试。");
        } catch (JSONException invalid) {
            throw new Exception(write ? UNKNOWN : BAD_READ);
        } finally {
            if (connection != null) connection.disconnect();
        }
        String code = field(response, "code");
        String msg = field(response, "msg");
        if ("401".equals(code) || msg.contains("未登录") || msg.contains("请登录")
                || msg.contains("重新登录") || msg.contains("登录失效") || msg.contains("登录过期")) throw new Expired();
        if ("10001".equals(code)) throw new Exception("请在学校官方网页完成验证，再次登录后核对记录。");
        if (response.has("code") && !"1".equals(code)) {
            if ("Seat/touch_qr_books".equals(path) && (msg.contains("不用重复签到") || msg.contains("无需重复签到"))) return response;
            throw new Exception(rejection(msg, write ? "学校未接受此次申请，请在官方系统核对。" : BAD_READ));
        }
        return response;
    }
}
