package cn.study.quyuan;

import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static cn.study.quyuan.Actions.normalize;
import static cn.study.quyuan.MainActivity.*;
import static cn.study.quyuan.SeatMapView.*;

/** A tap previews a seat. Only the separate action button leaves the map. */
final class SeatMap {
    private SeatMap() {}

    static List<Spot> layout(Actions.Room room, List<Library.Seat> rows,
                             Map<String,Library.Seat> options) {
        List<Spot> live = new ArrayList<>();
        Set<String> numbers = new HashSet<>();
        boolean complete = !rows.isEmpty();
        boolean matches = !room.positions.isEmpty();
        for (Library.Seat s : rows) {
            String no = normalize(s.no);
            if (!numbers.add(no)) return Collections.emptyList();
            boolean same = s.id.equals(room.numbers.get(no));
            if (!same) matches = false;
            if (!Float.isFinite(s.x) || !Float.isFinite(s.y)) complete = false;
            live.add(new Spot(no, s.x, s.y, s == options.get(no), same && room.power.contains(no)));
        }
        // Never infer locations by sorting seat numbers, or mix two coordinate systems.
        if (complete && (!matches || rows.size() == room.positions.size()) && distinct(live)) return live;
        if (!matches) return Collections.emptyList();
        List<Spot> local = new ArrayList<>();
        for (Spot s : room.positions) {
            Library.Seat choice = options.get(s.no);
            boolean enabled = choice != null && choice.id.equals(room.numbers.get(s.no));
            local.add(new Spot(s.no, s.x, s.y, enabled, s.power));
        }
        return local;
    }

    private static boolean distinct(List<Spot> points) {
        for (int i=0; i<points.size(); i++) {
            Spot a=points.get(i);
            for (int j=0; j<i; j++) {
                Spot b=points.get(j);
                if (Math.abs(a.x-b.x)<.1f && Math.abs(a.y-b.y)<.1f) return false;
            }
        }
        return true;
    }

    private static void key(MainActivity a, LinearLayout p, int color, String label) {
        View dot=a.add(p,new View(a),10,10,0,0);
        dot.setBackground(a.box(color,5,0));
        a.gap(p,4);
        a.add(p,a.text(label,12,INK,false),WRAP,WRAP,0,0);
        a.gap(p,12);
    }

    static void show(MainActivity a, Actions.Room room, String date, List<Spot> points,
                     String focus, String liveSummary, Consumer<String> choose,
                     Runnable numbers, Runnable refresh) {
        boolean live=liveSummary!=null;
        boolean shortScreen=a.getResources().getConfiguration().screenHeightDp<490;
        Dialog dialog=new Dialog(a,android.R.style.Theme_Material_Light_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root=a.col();
        root.setBackgroundColor(PAPER);
        int pad=a.dp(14);
        root.setPadding(pad,0,pad,shortScreen?0:pad);
        LinearLayout bar=a.add(root,a.row(),FULL,WRAP,0,0);
        TextView back=a.add(bar,a.text("‹ 返回",15,GREEN,true),56,48,0,0);
        a.hit(back,0,10,0,dialog::dismiss);
        TextView title=a.add(bar,a.text(room.name,17,INK,true),0,WRAP,0,1);
        title.setGravity(Gravity.CENTER);
        TextView list=a.add(bar,a.text("列表",15,GREEN,true),56,48,0,0);
        list.setGravity(Gravity.CENTER);
        a.hit(list,0,10,0,()->{dialog.dismiss();numbers.run();});
        String mode=live?liveSummary:"离线图 · 空闲待查";
        TextView subtitle=a.line(root,room.building+"  ·  "+date+"  ·  "+mode,13,MUTED,false,0);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout legend=a.add(root,a.row(),FULL,WRAP,shortScreen?3:13,0);
        legend.setGravity(Gravity.CENTER);
        key(a,legend,live?FREE:OFFLINE,live?"空闲":"座位");
        if(live)key(a,legend,DISABLED,"不可选");
        if(!room.power.isEmpty())key(a,legend,POWER,"插座参考");
        key(a,legend,SELECTED,"选中");

        TextView status=a.text("点选座位查看座号",14,INK,true);
        status.setGravity(Gravity.CENTER);
        TextView action=a.btn(live?"核对预约":"选用座号",true,()->{});
        action.setEnabled(false);
        action.setAlpha(.45f);
        Consumer<Spot> preview=s->{
            String state=!s.enabled?"不可选":live?"空闲":"未查空闲";
            status.setText(s.no+" 号  ·  "+state+(s.power?"  ·  插座参考位":""));
            action.setEnabled(s.enabled);
            action.setAlpha(s.enabled?1f:.45f);
            action.setText(!s.enabled?"不可选":live?"核对预约":"选用 "+s.no+" 号");
            action.setOnClickListener(v->{
                if(!s.enabled)return;
                dialog.dismiss();
                choose.accept(s.no);
            });
        };
        SeatMapView map=new SeatMapView(a,points,live,focus,preview);
        for(Spot s:points)if(s.no.equals(focus))preview.accept(s);
        a.add(root,map,FULL,0,shortScreen?3:12,1);
        map.setBackground(a.box(WHITE,16,LINE));
        map.setClipToOutline(true);
        LinearLayout tools=a.add(root,a.row(),FULL,WRAP,shortScreen?0:8,0);
        a.add(tools,a.opt("－",false,()->map.zoom(.6f)),50,WRAP,0,0)
                .setContentDescription("缩小座位图");
        a.gap(tools,6);
        a.add(tools,a.opt("全景",false,map::reset),0,WRAP,0,1);
        a.gap(tools,6);
        a.add(tools,a.opt("＋",false,()->map.zoom(1.7f)),50,WRAP,0,0)
                .setContentDescription("放大座位图");
        a.gap(tools,8);
        a.add(tools,a.opt(live?"刷新空位":"查实时空位",false,()->{
            dialog.dismiss();
            refresh.run();
        }),0,WRAP,0,1.7f);
        if(!shortScreen) {
            TextView tip=a.line(root,"双指缩放，拖动查看。点选后可核对座号。",12,MUTED,false,9);
            tip.setGravity(Gravity.CENTER);
        }
        LinearLayout footer=a.add(root,a.row(),FULL,WRAP,shortScreen?0:12,0);
        a.add(footer,status,0,WRAP,0,1);
        a.gap(footer,6);
        a.add(footer,action,WRAP,WRAP,0,0);
        dialog.setContentView(root);
        a.showSeats(dialog);
        Window window=dialog.getWindow();
        if(window!=null)window.setLayout(FULL,FULL);
    }
}
