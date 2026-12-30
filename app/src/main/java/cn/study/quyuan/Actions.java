package cn.study.quyuan;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.time.*;
import java.util.*;

final class Actions {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static LocalDate today() {return LocalDate.now(ZONE);}

    static final class Room {
        final String area, building, name;
        final Map<String,String> numbers = new LinkedHashMap<>();
        final List<SeatMapView.Spot> positions = new ArrayList<>();
        final Set<String> power = new HashSet<>();
        Room(JSONObject r) throws Exception {
            area = r.getString("area");
            building = r.getString("building");
            name = r.getString("room");
            JSONArray seats = r.getJSONArray("seats");
            for(int i=0; i<seats.length(); i++) {
                JSONObject s=seats.getJSONObject(i);
                String no=s.getString("no");
                numbers.put(no,s.getString("id"));
                if(s.getBoolean("power")) power.add(no);
                double x=s.optDouble("x"), y=s.optDouble("y");
                if(x>=0 && y>=0 && x<=100 && y<=100)
                    positions.add(new SeatMapView.Spot(no,(float)x,(float)y,true,power.contains(no)));
            }
        }
        String title() {return building+" · "+name;}
    }

    private static List<Room> rooms;
    static synchronized List<Room> rooms(Context c) {
        if(rooms!=null) return rooms;
        List<Room> built=new ArrayList<>();
        try(InputStream in=c.getAssets().open("rooms.json")) {
            byte[] buf=new byte[8192];
            ByteArrayOutputStream b=new ByteArrayOutputStream();
            int n;
            while((n=in.read(buf))!=-1) b.write(buf,0,n);
            JSONArray items = new JSONArray(b.toString("UTF-8"));
            for(int i=0;i<items.length();i++) built.add(new Room(items.getJSONObject(i)));
        } catch(Exception error) {throw new IllegalStateException("自习室目录损坏，请重新安装。");}
        rooms=Collections.unmodifiableList(built);
        return rooms;
    }

    static String normalize(String no) {
        if(no.matches("[0-9]{1,3}")) return String.format(Locale.US,"%03d",Integer.parseInt(no));
        return no;
    }

    static List<Library.Seat> filter(Room r,List<Library.Seat> free,String mode,String wanted) {
        List<Library.Seat> matched=new ArrayList<>();
        for(Library.Seat s:free) {
            String no=normalize(s.no);
            if("one".equals(mode) && (!no.equals(wanted) || (r.numbers.containsKey(no) &&
                    !s.id.equals(r.numbers.get(no))))) continue;
            if("power".equals(mode) && !(r.power.contains(no) && s.id.equals(r.numbers.get(no)))) continue;
            if("one".equals(mode) || "power".equals(mode) || "any".equals(mode)) matched.add(s);
        }
        return matched;
    }

    static boolean same(Library.Record r,JSONObject p,boolean in) {
        return r.complete() &&
                r.day.equals(p.optString("day")) && r.id.equals(p.optString("id")) &&
                r.no.equals(p.optString("no")) && r.room.equals(p.optString("room")) &&
                (in ? r.pending() : r.using());
    }

    private static final Object ACTION_LOCK = new Object();
    // A scheduled job may already have claimed its task when a user confirms the same action.
    // Do not queue it behind the first request: school records can take time to update.
    private static final Set<List<String>> IN_FLIGHT = Collections.synchronizedSet(new HashSet<>());
    static String execute(Context c, JSONObject p) throws Exception {
        String kind = p.getString("kind");
        // A cancel and a check-in for the same reservation must not race each other.
        List<String> target = Arrays.asList(p.optString("revision"), "book".equals(kind)?"book":"record", p.getString("day"),
                p.optString("book".equals(kind) ? "area" : "id"));
        if (!IN_FLIGHT.add(target)) throw new Exception("同一操作正在执行，未重复提交。请稍后核对预约。");
        try {
            synchronized (ACTION_LOCK) { return submit(c,p); }
        } finally {
            IN_FLIGHT.remove(target);
        }
    }

    private static String submit(Context c, JSONObject p) throws Exception {
        String token=Session.get(c);
        Plans.requireActive(c,p);
        String kind=p.getString("kind");
        String day=p.getString("day");
        if("book".equals(kind)) {
            LocalDate queryDay=today();
            if(!queryDay.toString().equals(day) && !queryDay.plusDays(1).toString().equals(day))
                throw new Exception("预约日期已变化，请重新选择。");
            Room r=null;
            for(Room item:rooms(c)) if(item.area.equals(p.optString("area"))) r=item;
            if(r==null) throw new Exception("未找到目标房间。");
            List<Library.Seat> free=Library.seats(token,r.area,day);
            List<Library.Seat> options;
            if(p.has("seatId")) {
                options=new ArrayList<>();
                for(Library.Seat s:free) if(normalize(s.no).equals(p.optString("no"))
                        && s.id.equals(p.optString("seatId")) && s.segment.equals(p.optString("segment"))) options.add(s);
            } else options=filter(r,free,p.optString("mode"),p.optString("no"));
            if(options.isEmpty()) throw new Exception("没有符合条件的空位，未提交预约。");
            if("one".equals(p.optString("mode")) && options.size()!=1)
                throw new Exception("座号有重复，已停止预约。");
            Library.Seat chosen=options.get(new Random().nextInt(options.size()));
            if(!token.equals(Session.get(c))) throw new Exception("账号已变化，请重新查询。");
            Plans.requireActive(c,p);
            if(!queryDay.equals(today())) throw new Exception("查询期间已跨日，请重新查询，未提交预约。");
            return Library.book(token,chosen)+" · "+normalize(chosen.no)+" 号";
        }
        if("cancel".equals(kind)) return cancelReservation(c,p,token);
        if(!"in".equals(kind) && !"out".equals(kind)) throw new Exception("未知操作");
        boolean in="in".equals(kind);
        if(!today().toString().equals(day)) throw new Exception("只能操作当天的预约。");
        int found=0, matchingIds=0, eligible=0;
        for(Library.Record r:Library.records(token)) {
            if(r.id.equals(p.optString("id"))) matchingIds++;
            if(same(r,p,in)) found++;
            if(in && (r.day.equals(day)||r.day.isEmpty()) && (r.active() || r.status.isEmpty())) eligible++;
        }
        if(found!=1 || matchingIds!=1) throw new Exception("没有找到唯一匹配、可"+(in?"签到":"签退")+"的预约，未提交。请刷新后核对。");
        if(in && eligible!=1) throw new Exception("当天有多条可能生效的预约。原项目按账号签到，无法确定目标，请到学校系统核对。");
        if(!token.equals(Session.get(c)) || !today().toString().equals(day)) throw new Exception("日期或账号已变化。");
        Plans.requireActive(c,p);
        String result=in?Library.checkIn(token):Library.checkOut(token,p.getString("id"));
        if(!p.has("key")) {
            // An old response must never cancel a new session's task for the same reservation.
            for(JSONObject scheduled:Plans.pending(c))
                if(p.optString("revision").equals(scheduled.optString("revision")) &&
                        kind.equals(scheduled.optString("kind")) && p.getString("id").equals(scheduled.optString("id")) &&
                        day.equals(scheduled.optString("day"))) Plans.cancel(c,scheduled.optString("key"));
        }
        return result;
    }

    private static String cancelReservation(Context c,JSONObject p,String token) throws Exception {
        LocalDate now=today();
        String day=p.getString("day"), id=p.getString("id");
        if(p.has("key") || !p.has("revision") ||
                !(now.toString().equals(day) || now.plusDays(1).toString().equals(day)))
            throw new Exception("请从今天或明天的预约记录中重新选择。");
        Library.Record target=null;
        for(Library.Record r:Library.records(token)) {
            if(!id.equals(r.id))continue;
            if(target!=null)throw new Exception("预约编号重复，未取消。请刷新后核对。");
            target=r;
        }
        if(target==null || !target.canCancel() || !same(target,p,true))
            throw new Exception("预约信息已变化或当前不可取消。请刷新后核对。");
        if(!token.equals(Session.get(c)) || !now.equals(today()))
            throw new Exception("日期或账号已变化，未取消。");
        Plans.requireActive(c,p);
        String message=Library.cancelReservation(token,id);
        Plans.reservationCancelled(c,p);
        return message;
    }
}
