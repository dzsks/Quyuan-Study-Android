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
import java.time.Instant;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.OffsetDateTime;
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
    private static final Pattern SHORT_DATE = Pattern.compile(
            "^([0-9]{1,2})[-/.月]([0-9]{1,2})日?(?:$|[ （(周星])");
    private static final ZoneId CAMPUS = ZoneId.of("Asia/Shanghai");

    static final class Expired extends Exception {
        Expired() { super("登录已失效，请重新在学校页面登录。"); }
    }

    static final class Seat {
        final String id, no, segment;
        final boolean available;
        final float x, y;
        Seat(String id, String no, String segment, boolean available, float x, float y) {
            this.id = id;
            this.no = no;
            this.segment = segment;
            this.available = available;
            this.x = x;
            this.y = y;
        }
    }

    static final class Record {
        final String id, day, room, no, status;
        private final boolean cancellationAllowed;
        Record(String id, String day, String room, String no, String status) {
            this(id,day,room,no,status,true);
        }
        private Record(String id, String day, String room, String no, String status, boolean allowed) {
            this.id = id;
            this.day = day;
            this.room = room;
            this.no = no;
            this.status = status;
            this.cancellationAllowed = allowed;
        }

        boolean pending() {
            return "预约成功".equals(status) || "预约开始提醒".equals(status)
                    || "已预约".equals(status) || "待签到".equals(status);
        }
        boolean using() { return "使用中".equals(status); }
        boolean canCancel() { return cancellationAllowed && complete() && pending(); }
        boolean active() { return pending() || using(); }
        boolean complete() {
            return !day.isEmpty() && !id.isEmpty() && !room.isEmpty() && !no.isEmpty() && !status.isEmpty();
        }

        String missing() {
            List<String> fields = new ArrayList<>();
            if (day.isEmpty()) fields.add("使用日期");
            if (id.isEmpty()) fields.add("预约编号");
            if (room.isEmpty()) fields.add("自习室");
            if (no.isEmpty()) fields.add("座号");
            if (status.isEmpty()) fields.add("预约状态");
            return String.join("、", fields);
        }
    }

    private static String field(JSONObject object, String... keys) {
        for (String key : keys) {
            Object value = object.opt(key);
            if (value instanceof String || value instanceof Number) {
                String text = value.toString().trim();
                if (!text.isEmpty() && !"null".equalsIgnoreCase(text) && !"undefined".equalsIgnoreCase(text)
                        && !"-".equals(text) && !"--".equals(text)) return text;
            }
        }
        return "";
    }

    private static LocalDate fullDate(String text) {
        if (text.matches("20[0-9]{6}")) return LocalDate.parse(text, DateTimeFormatter.BASIC_ISO_DATE);
        if (text.matches("[1-9][0-9]{9}([0-9]{3})?")) {
            long value = Long.parseLong(text);
            Instant time = text.length() == 10 ? Instant.ofEpochSecond(value) : Instant.ofEpochMilli(value);
            return time.atZone(CAMPUS).toLocalDate();
        }
        if (text.matches("20[0-9]{2}-[0-9]{2}-[0-9]{2}[T ].*(Z|[+-][0-9]{2}:[0-9]{2})")) {
            return OffsetDateTime.parse(text.replace(' ', 'T')).atZoneSameInstant(CAMPUS).toLocalDate();
        }
        Matcher match = DATE.matcher(text);
        if (!match.find()) return null;
        return LocalDate.of(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)),
                Integer.parseInt(match.group(3)));
    }

    // Only use dates of occupancy. createTime may be the day before the reservation.
    private static String recordDate(JSONObject record, LocalDate today) {
        LocalDate day = null;
        MonthDay shortDay = null;
        try {
            for (String key : new String[]{"day", "useDate", "use_date", "seatDate", "reservationDate",
                    "beginTime", "begin_time", "startTime", "start_time", "start", "date", "timeDate",
                    "timeStr", "dateTime", "showTime"}) {
                String text = field(record, key);
                if (text.isEmpty()) continue;
                LocalDate value = fullDate(text);
                if ("今天".equals(text) || "今日".equals(text)) value = today;
                if ("明天".equals(text) || "明日".equals(text)) value = today.plusDays(1);
                if (value != null) {
                    if (day != null && !day.equals(value)) return "";
                    day = value;
                } else {
                    Matcher m = SHORT_DATE.matcher(text);
                    if (!m.find()) continue;
                    MonthDay md = MonthDay.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
                    if (shortDay != null && !shortDay.equals(md)) return "";
                    shortDay = md;
                }
            }
            if (shortDay != null) {
                if (day != null && !shortDay.equals(MonthDay.from(day))) return "";
                if (day == null && shortDay.equals(MonthDay.from(today))) day = today;
                if (day == null && shortDay.equals(MonthDay.from(today.plusDays(1)))) day = today.plusDays(1);
            }
            return day == null ? "" : day.toString();
        } catch (DateTimeException invalid) {
            return "";
        }
    }

    static Record parseRecord(JSONObject row, LocalDate today) {
        String no=field(row,"no","seatNo","seat_no","name","seatName","seat_name");
        if (conflictingNumber(no, field(row,"name"))) no="";
        String status=field(row,"statusName","status_name","statusText","status_text");
        String alternate=field(row,"status_name");
        if (!alternate.isEmpty() && !alternate.equals(status)) status="";
        return new Record(field(row, "id", "recordId", "record_id", "reservationId", "reservation_id",
                "bookId", "book_id", "bookingId", "booking_id"), recordDate(row, today),
                field(row, "nameMerge", "name_merge", "area_name", "areaName", "roomName", "room_name"),
                no, status, !row.has("cancel") || "0".equals(field(row,"cancel")));
    }

    private static boolean conflictingNumber(String number, String name) {
        return number.matches("[0-9]{1,3}") && name.matches("[0-9]{1,3}") &&
                !Actions.normalize(number).equals(Actions.normalize(name));
    }

    // Read only a single page entry. Do not keep the response or repeat a failed write.
    static void checkSession(String token) throws Exception {
        post(token, "Member/seat", new JSONObject().put("page", 1).put("limit", 1), false);
    }

    static List<Record> records(String token) throws Exception {
        JSONObject result = post(token, "Member/seat",
                new JSONObject().put("page", 1).put("limit", 100), false);
        JSONObject page = result.optJSONObject("data");
        JSONArray rows = (page == null ? result : page).optJSONArray("data");
        if (rows == null) throw new Exception(BAD_READ);
        List<Record> records = new ArrayList<>();
        LocalDate today = LocalDate.now(CAMPUS);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) throw new Exception(BAD_READ);
            records.add(parseRecord(row, today));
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
        return freeSeats(seatRows(token, area, day));
    }

    static List<Seat> freeSeats(List<Seat> rows) {
        List<Seat> free = new ArrayList<>();
        for (Seat s : rows) if (s.available) free.add(s);
        return free;
    }

    private static float center(JSONObject row, String point, String size) {
        double start = row.optDouble(point, Double.NaN);
        double length = row.has(size) ? row.optDouble(size, Double.NaN) : 0;
        double value = start + length / 2;
        return start >= 0 && length >= 0 && value <= 100 ? (float) value : Float.NaN;
    }

    // Keep non-free seats for the map only. All booking paths use the filtered list.
    static List<Seat> seatRows(String token, String area, String day) throws Exception {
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
        return parseSeats(rows, area, field(time, "id"));
    }

    static List<Seat> parseSeats(JSONArray rows, String area, String segment) throws Exception {
        if (rows == null) throw new Exception(BAD_READ);
        List<Seat> seats = new ArrayList<>();
        Set<String> used = new HashSet<>();
        Set<String> numbers = new HashSet<>();
        boolean hasStatus = false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String room = field(row, "area");
            if (!room.isEmpty() && !area.equals(room)) continue;
            String status = field(row, "status_name", "statusName");
            if (!status.isEmpty()) hasStatus = true;
            String id = field(row, "id");
            String no = field(row, "no", "name");
            if (conflictingNumber(no,field(row,"name")) || (!no.isEmpty() && !numbers.add(Actions.normalize(no))))
                throw new Exception("学校返回的座号有冲突，请刷新后核对。");
            if (!id.isEmpty() && !no.isEmpty()) {
                if (!used.add(id)) throw new Exception("学校返回了重复的座位编号，请刷新后再选。");
                boolean available = "空闲".equals(status) && status.equals(field(row,"statusName","status_name"));
                seats.add(new Seat(id, no, segment, available,
                        center(row, "point_x", "width"), center(row, "point_y", "height")));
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

    // As in upstream old_py/get_seat.py, use the reservation's id, never the seat's space id.
    static String cancelReservation(String token, String recordId) throws Exception {
        if (recordId == null || recordId.trim().isEmpty()) throw new Exception("缺少预约编号，未取消。");
        JSONObject response = post(token, "Space/cancel", new JSONObject().put("id",recordId), true);
        return cancelOutcome(response);
    }

    static String cancelOutcome(JSONObject response) throws Exception {
        String msg=field(response,"msg","message");
        if (msg.contains("失败") || msg.contains("不可取消") || msg.contains("无法取消")
                || msg.contains("不能取消") || msg.contains("不允许取消"))
            throw new Exception("学校未确认本次取消，请刷新预约记录核对。");
        if ("1".equals(field(response,"code")) || (!response.has("code") &&
                ("取消成功".equals(msg) || "取消预约成功".equals(msg)))) return "取消预约成功";
        throw new Exception(UNKNOWN);
    }

    private static String outcome(JSONObject result, String success) throws Exception {
        String msg = field(result, "msg");
        if ("1".equals(field(result, "code")) || success.equals(msg)
                || ("签退成功".equals(success) && "完全离开操作成功".equals(msg))) return success;
        throw new Exception(rejection(msg, UNKNOWN));
    }

    // Only show known messages. Unknown responses can contain account or session details.
    private static String rejection(String msg, String fallback) {
        if (msg.contains("不可取消") || msg.contains("无法取消") || msg.contains("不能取消")
                || msg.contains("不允许取消")) return "学校当前不允许取消这条预约，请核对预约状态和取消时限。";
        if (msg.contains("已取消")) return "该预约可能已取消，请刷新记录核对。";
        if (msg.matches("开放预约时间[：: ]?[0-9]{1,2}:[0-9]{2}")) return msg;
        if (msg.contains("已存在座位预约") || msg.contains("重复预约")) return "这个时段已有预约，请查看预约记录。";
        if (msg.contains("不可预约") || msg.contains("已被预约")) return "这个座位暂不可预约，请刷新后重新选择。";
        if (msg.contains("预约未生效")) return "该预约尚未生效，请核对到馆时间。";
        if (msg.contains("尚未开放") || msg.contains("未到预约时间")) return "预约暂未开放。";
        if (msg.contains("签到时间")) return "学校未允许本次操作，请核对签到时间。";
        if (msg.contains("验证码") || msg.contains("额外验证")) return "请在学校官方网页完成验证后再核对记录。";
        return fallback;
    }

    private static boolean needsVerification(String code, String msg) {
        return "10001".equals(code) || msg.contains("验证码") || msg.contains("核验")
                || msg.contains("人脸识别") || msg.contains("额外验证") || msg.contains("完成验证")
                || msg.contains("进行验证") || msg.contains("需要验证");
    }

    static boolean loginExpired(String code, String message) {
        String msg = message == null ? "" : message.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("\\s+", "").replace("登陆","登录");
        if (needsVerification(code, msg)) return false;
        if ("401".equals(code)) return true;
        if (msg.contains("无需重新登录") || msg.contains("不用重新登录") || msg.contains("不必重新登录"))
            return false;
        // A booking voucher can expire without affecting the account.
        if (msg.matches(".*(登录|会话|令牌|token|session)(态|状态|信息|凭证)?(已|已经|has|is)?(失效|过期|无效|超时|expired|invalid).*")
                || msg.contains("invalidtoken") || msg.contains("notloggedin")
                || msg.contains("未登录") || msg.contains("没有登录"))
            return true;
        if (msg.contains("验证") || msg.contains("官网") || msg.contains("网站")) return false;
        return msg.contains("请先登录") || msg.contains("重新登录") || msg.contains("请登录后")
                || msg.matches(".*请登录[！!。.]?");
    }

    // The server may report an extra check in a 401/403 body. A bare 403 is inconclusive.
    static void checkAuthResponse(JSONObject body, int http) throws Exception {
        String code = field(body, "code");
        String msg = field(body, "msg", "message");
        if ((http != 200 || !"1".equals(code)) && needsVerification(code, msg))
            throw new Exception("请在学校官方网页完成验证，再次登录后核对记录。");
        if (http == 401 || loginExpired(code, msg)) throw new Expired();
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
            if (status >= 300 && status < 400) {
                String location = connection.getHeaderField("Location");
                if (location != null && location.matches("https://ids[.]qfnu[.]edu[.]cn(:443)?/authserver/login([?#].*)?"))
                    throw new Expired();
            }
            if (status == 401 || status == 403) {
                try (InputStream error = connection.getErrorStream()) {
                    if (error != null) checkAuthResponse(readBody(error), status);
                } catch (IOException | JSONException ignored) { }
                if (status == 401) throw new Expired();
            }
            if (status < 200 || status >= 300) {
                throw new Exception(write ? UNKNOWN : "学校服务响应异常（HTTP " + status + "），请稍后重试。");
            }
            try (InputStream in = connection.getInputStream()) {
                response = readBody(in);
            }
        } catch (IOException | SecurityException network) {
            throw new Exception(write ? UNKNOWN : "无法连接学校服务，请检查网络后重试。");
        } catch (JSONException invalid) {
            throw new Exception(write ? UNKNOWN : BAD_READ);
        } finally {
            if (connection != null) connection.disconnect();
        }
        String code = field(response, "code");
        String msg = field(response, "msg", "message");
        checkAuthResponse(response, 200);
        if (response.has("code") && !"1".equals(code)) {
            if ("Seat/touch_qr_books".equals(path) && (msg.contains("不用重复签到") || msg.contains("无需重复签到"))) return response;
            throw new Exception(rejection(msg, write ? "学校未接受此次申请，请在官方系统核对。" : BAD_READ));
        }
        return response;
    }

    private static JSONObject readBody(InputStream in) throws IOException, JSONException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) != -1) {
            if (body.size() + n > 4 * 1024 * 1024) throw new IOException();
            body.write(chunk, 0, n);
        }
        return new JSONObject(body.toString("UTF-8"));
    }
}
