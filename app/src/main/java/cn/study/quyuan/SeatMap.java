package cn.study.quyuan;

import android.app.Dialog;
import android.view.Gravity;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static cn.study.quyuan.Actions.normalize;
import static cn.study.quyuan.MainActivity.FULL;
import static cn.study.quyuan.MainActivity.WRAP;
import static cn.study.quyuan.SeatMapView.*;

/** A tap previews a seat. Only the separate action button leaves the map. */
final class SeatMap {
    private SeatMap() {}

    static List<Spot> layout(Actions.Room room, List<Library.Seat> rows,
                             Map<String,Library.Seat> options) {
        List<Spot> live = new ArrayList<>();
        Set<String> numbers = new HashSet<>();
        Set<String> ids = new HashSet<>();
        Set<String> confirmed = new HashSet<>();
        boolean matches = !room.positions.isEmpty();
        for (Library.Seat s : rows) {
            if (s == null || s.id == null || s.id.trim().isEmpty() || s.no == null ||
                    s.no.trim().isEmpty() || !ids.add(s.id)) return Collections.emptyList();
            String no = normalize(s.no);
            if (!numbers.add(no)) return Collections.emptyList();
            boolean same = s.id.equals(room.numbers.get(no));
            if (!same) matches = false;
            boolean enabled = s.available && s == options.get(no) &&
                    s.segment != null && !s.segment.trim().isEmpty();
            if (enabled) confirmed.add(no);
            live.add(new Spot(no, s.x, s.y, enabled, same && room.power.contains(no)));
        }
        // Never infer locations by sorting seat numbers, or mix two coordinate systems.
        if ((!matches || rows.size() == room.numbers.size()) && usable(live)) return live;
        if (!matches || !offlineLayout(room)) return Collections.emptyList();
        List<Spot> local = new ArrayList<>();
        for (Spot s : room.positions) {
            // A stale entry in the option list must never light up a missing seat.
            local.add(new Spot(s.no, s.x, s.y, confirmed.contains(s.no), s.power));
        }
        return local;
    }

    private static boolean offlineLayout(Actions.Room room) {
        if (room.positions.size() != room.numbers.size()) return false;
        Set<String> ids = new HashSet<>();
        for (Spot s : room.positions) {
            String id = room.numbers.get(s.no);
            if (id == null || id.trim().isEmpty() || !ids.add(id)) return false;
        }
        return usable(room.positions);
    }

    private static boolean usable(List<Spot> points) {
        if (points.isEmpty()) return false;
        float left=100, right=0, top=100, bottom=0;
        for (Spot s : points) {
            if (!(s.x>=0 && s.x<=100 && s.y>=0 && s.y<=100)) return false;
            left=Math.min(left,s.x);
            right=Math.max(right,s.x);
            top=Math.min(top,s.y);
            bottom=Math.max(bottom,s.y);
        }
        // A single near-overlap would shrink every marker in the room to a speck.
        float minPitch = Math.max(.1f, Math.max((right-left)*ASPECT, bottom-top)/100);
        for (int i=0; i<points.size(); i++) {
            Spot a=points.get(i);
            for (int j=0; j<i; j++) {
                if (a.gap(points.get(j)) < minPitch) return false;
            }
        }
        return true;
    }

    private static void key(MainActivity a, LinearLayout p, SeatMapView map, Symbol symbol, String label) {
        if(p.getChildCount()>0)a.gap(p,12);
        a.add(p,map.legend(symbol),17,17,0,0);
        a.gap(p,3);
        a.add(p,a.text(label,12,a.palette.ink,false),WRAP,WRAP,0,0);
    }

    static void show(MainActivity a, Actions.Room room, String date, List<Spot> points,
                     String focus, String liveSummary, Consumer<String> choose,
                     Consumer<String> numbers, Consumer<String> refresh) {
        boolean live=liveSummary!=null;
        if (points.isEmpty() || (!live && !offlineLayout(room))) {
            a.toast("位置数据不完整，已切换到座号列表");
            numbers.accept(focus);
            return;
        }
        Spot[] candidate={null};
        Palette palette=a.palette;
        boolean shortScreen=a.getResources().getConfiguration().screenHeightDp<490;
        int width=a.getResources().getConfiguration().screenWidthDp;
        boolean sidebar=shortScreen && width>=480;
        Dialog dialog=new Dialog(a,palette.style());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root=a.col();
        root.setClipToPadding(false);
        root.setBackgroundColor(palette.bg);
        int pad=a.dp(shortScreen || width<360?9:14);
        root.setPadding(pad,0,pad,shortScreen?0:pad);
        LinearLayout bar=a.add(root,a.row(),FULL,WRAP,0,0);
        TextView back=a.add(bar,a.text("‹ 返回",15,palette.accent,true),56,48,0,0);
        a.hit(back,0,10,0,dialog::dismiss);
        TextView title=a.add(bar,a.text(room.name,17,palette.ink,true),0,WRAP,0,1);
        title.setGravity(Gravity.CENTER);
        TextView list=a.add(bar,a.text("列表",15,palette.accent,true),56,48,0,0);
        list.setGravity(Gravity.CENTER);
        a.hit(list,0,10,0,()->{
            dialog.dismiss();
            numbers.accept(candidate[0]==null?"":candidate[0].no);
        });
        String mode=live?liveSummary:"离线图 · 空闲待查";
        TextView subtitle=a.line(root,room.building+"  ·  "+date+"  ·  "+mode,13,palette.muted,false,0);
        subtitle.setGravity(Gravity.CENTER);

        TextView status=a.text("点选座位查看座号",14,palette.ink,true);
        status.setGravity(Gravity.CENTER);
        TextView action=a.btn(live?"核对预约":"选用座号",true,()->{
            Spot s=candidate[0];
            if(s==null || !s.enabled)return;
            dialog.dismiss();
            choose.accept(s.no);
        });
        action.setEnabled(false);
        action.setAlpha(.45f);
        Consumer<Spot> preview=s->{
            candidate[0]=s;
            String state=!s.enabled?"不可选":live?"空闲":"未查空闲";
            status.setText(s.no+" 号 · "+state+(s.power?" · 插座参考位":""));
            action.setEnabled(s.enabled);
            action.setAlpha(s.enabled?1f:.45f);
            action.setText(!s.enabled?"不可选":live?"核对预约":"选用 "+s.no+" 号");
        };
        SeatMapView map=new SeatMapView(a,palette,points,live,focus,preview);
        for(Spot s:points)if(s.no.equals(focus))preview.accept(s);
        LinearLayout legend=a.add(root,a.row(),FULL,WRAP,shortScreen?4:13,0);
        legend.setGravity(Gravity.CENTER);
        key(a,legend,map,Symbol.SEAT,live?"空闲":"座位");
        if(live)key(a,legend,map,Symbol.UNAVAILABLE,"不可选");
        boolean power=!room.power.isEmpty();
        float fontScale=a.getResources().getConfiguration().fontScale;
        int count=2+(live?1:0)+(power?1:0);
        int characters=4+(live?3:0)+(power?4:0);
        if(count>2 && a.dp(count*32-12+Math.round(12*characters*fontScale))+2*pad>a.dp(width)) {
            legend=a.add(root,a.row(),FULL,WRAP,5,0);
            legend.setGravity(Gravity.CENTER);
        }
        if(power)key(a,legend,map,Symbol.POWER,"插座参考");
        key(a,legend,map,Symbol.SELECTED,"选中");
        LinearLayout controls=root;
        if(sidebar) {
            LinearLayout area=a.add(root,a.row(),FULL,0,5,1);
            a.add(area,map,0,FULL,0,1);
            a.gap(area,10);
            ScrollView scroll=a.add(area,new ScrollView(a),188,FULL,0,0);
            controls=a.col();
            scroll.addView(controls);
        } else {
            a.add(root,map,FULL,0,shortScreen?3:12,1);
        }
        map.setBackground(a.box(palette.surface,20,palette.line));
        map.setClipToOutline(true);
        LinearLayout tools=a.add(controls,a.row(),FULL,WRAP,shortScreen?0:8,0);
        a.add(tools,a.opt("－",false,()->map.zoom(.6f)),50,WRAP,0,0)
                .setContentDescription("缩小座位图");
        a.gap(tools,6);
        a.add(tools,a.opt("全景",false,map::reset),0,WRAP,0,1);
        a.gap(tools,6);
        a.add(tools,a.opt("＋",false,()->map.zoom(1.7f)),50,WRAP,0,0)
                .setContentDescription("放大座位图");
        TextView reload=a.opt(live?"刷新空位":"查实时空位",false,()->{
            dialog.dismiss();
            refresh.accept(candidate[0]==null?"":candidate[0].no);
        });
        if(sidebar) {
            a.add(controls,reload,FULL,WRAP,6,0);
            a.add(controls,status,FULL,WRAP,12,0);
            a.add(controls,action,FULL,WRAP,10,0);
        } else {
            a.gap(tools,8);
            a.add(tools,reload,0,WRAP,0,1.7f);
        }
        if(!shortScreen) {
            TextView tip=a.line(root,"双指缩放，拖动查看。点选后可核对座号。",12,palette.muted,false,9);
            tip.setGravity(Gravity.CENTER);
        }
        if(!sidebar) {
            LinearLayout footer=a.add(root,a.row(),FULL,WRAP,shortScreen?0:12,0);
            a.add(footer,status,0,WRAP,0,1);
            a.gap(footer,6);
            a.add(footer,action,WRAP,WRAP,0,0);
        }
        dialog.setContentView(root);
        a.showSeats(dialog);
        StudyUI.enter(map,0,a.dp(10));
        Window window=dialog.getWindow();
        if(window!=null){
            window.setLayout(FULL,FULL);
            palette.bars(window);
        }
    }
}
