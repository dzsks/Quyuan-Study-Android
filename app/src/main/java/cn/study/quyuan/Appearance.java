package cn.study.quyuan;

import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import static cn.study.quyuan.MainActivity.*;

/** The underlying page stays in place so the user can preview each choice. */
final class Appearance {
    private final MainActivity a;
    private final Dialog dialog;
    private final ScrollView scroll;
    private final LinearLayout sheet;

    Appearance(MainActivity a) {
        this.a=a;
        dialog=new Dialog(a,a.palette.dialog());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        scroll=new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        sheet=a.col();
        sheet.setPadding(a.dp(19),a.dp(12),a.dp(19),a.dp(14));
        scroll.addView(sheet);
        dialog.setContentView(scroll);
        dialog.setCanceledOnTouchOutside(true);
    }

    void show() {
        Window w=dialog.getWindow();
        if(w==null)return;
        w.setGravity(Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        w.setBackgroundDrawable(new ColorDrawable(0));
        w.setDimAmount(.26f);
        drawPanel();
        dialog.show();
        a.track(dialog);
        w.setLayout(a.dp(Math.min(510,a.getResources().getConfiguration().screenWidthDp)),WRAP);
        StudyUI.enter(sheet,0,a.dp(24));
    }

    private void change(int mode,int tone,boolean pattern,boolean dynamic) {
        Palette prior=a.palette;
        if(prior.mode==mode && prior.tone==tone && prior.pattern==pattern && prior.dynamic==dynamic)return;
        int y=scroll.getScrollY();
        a.applyPalette(new Palette(a,mode,tone,pattern,dynamic));
        drawPanel();
        if(y>0)scroll.post(()->scroll.scrollTo(0,y));
    }

    private void drawPanel() {
        Palette p=a.palette;
        sheet.removeAllViews();
        scroll.setBackground(a.box(p.surface,26,0));
        scroll.setClipToOutline(true);
        LinearLayout title=a.add(sheet,a.row(),FULL,WRAP,0,0);
        a.add(title,a.text("外观设置",22,p.ink,true),0,WRAP,0,1);
        TextView done=a.add(title,a.text("完成",14,p.onFill,true),66,48,0,0);
        done.setGravity(Gravity.CENTER);
        a.hit(done,p.fill,24,0,dialog::dismiss);

        a.line(sheet,"显示模式",13,p.muted,true,13);
        LinearLayout modes=a.add(sheet,a.row(),FULL,WRAP,9,0);
        for(int i=0;i<Palette.MODES.length;i++){
            int k=i;
            if(i>0)a.gap(modes,8);
            boolean selected=p.mode==i;
            LinearLayout tile=a.add(modes,a.col(),0,WRAP,0,1);
            tile.setPadding(a.dp(3),a.dp(10),a.dp(3),a.dp(9));
            a.add(tile,StudyUI.preview(a,i,p),FULL,48,0,0);
            TextView text=a.line(tile,Palette.MODES[i],13,selected?p.accent:p.ink,selected,6);
            text.setGravity(Gravity.CENTER);
            a.hit(tile,selected?p.soft:p.bg,16,selected?p.accent:0,()->change(k,p.tone,p.pattern,p.dynamic));
            tile.setSelected(selected);
            text.setSelected(selected);
        }
        a.line(sheet,"主题色",13,p.muted,true,17);
        LinearLayout phone=a.add(sheet,a.row(),FULL,WRAP,3,0);
        boolean supported=p.phoneColor!=0;
        View dot=a.add(phone,new View(a),18,18,0,0);
        dot.setBackground(a.box(supported?p.phoneColor:p.line,9,0));
        a.gap(phone,10);
        LinearLayout caption=a.add(phone,a.col(),0,WRAP,0,1);
        a.line(caption,"跟随手机主题色",15,supported?p.ink:p.muted,false,0);
        if(!supported)a.line(caption,"当前系统未提供动态配色",12,p.muted,false,3);
        Switch follow=a.add(phone,new Switch(a),WRAP,52,0,0);
        follow.setContentDescription("跟随手机主题色");
        follow.setChecked(p.dynamic);
        follow.setEnabled(supported);
        a.tintSwitch(follow);
        if(supported) {
            a.hit(phone,0,12,0,()->change(p.mode,p.tone,p.pattern,!p.dynamic));
            follow.setOnClickListener(v->change(p.mode,p.tone,p.pattern,follow.isChecked()));
        }
        int columns=a.getResources().getConfiguration().screenWidthDp<330 ||
                a.getResources().getConfiguration().fontScale>1.45f?3:6;
        LinearLayout tones=null;
        for(int n=0;n<Palette.ORDER.length;n++){
            if(n%columns==0)tones=a.add(sheet,a.row(),FULL,WRAP,3,0);
            int i=Palette.ORDER[n];
            boolean selected=!p.dynamic && p.tone==i;
            int color=p.swatch(i);
            LinearLayout item=a.add(tones,a.col(),0,WRAP,0,1);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout ring=a.add(item,a.row(),44,44,5,0);
            ring.setGravity(Gravity.CENTER);
            ring.setBackground(a.box(p.surface,22,selected?p.accent:0));
            View sample=a.add(ring,selected?StudyUI.icon(a,StudyUI.CHECK,p.onFill):new View(a),36,36,0,0);
            sample.setPadding(a.dp(7),a.dp(7),a.dp(7),a.dp(7));
            sample.setBackground(a.box(color,18,0));
            TextView name=a.line(item,Palette.COLORS[i],12,selected?p.accent:p.muted,selected,5);
            name.setGravity(Gravity.CENTER);
            a.hit(item,0,16,0,()->change(p.mode,i,p.pattern,false));
            item.setSelected(selected);
            name.setSelected(selected);
        }
        a.rule(sheet,17);
        LinearLayout row=a.add(sheet,a.row(),FULL,WRAP,4,0);
        a.add(row,StudyUI.icon(a,StudyUI.STAR,p.ink),20,20,0,0);
        a.gap(row,10);
        a.add(row,a.text("背景纹样",15,p.ink,false),0,WRAP,0,1);
        Switch pattern=a.add(row,new Switch(a),WRAP,52,0,0);
        pattern.setChecked(p.pattern);
        pattern.setContentDescription("背景纹样");
        a.tintSwitch(pattern);
        Runnable toggle=()->change(p.mode,p.tone,!p.pattern,p.dynamic);
        a.hit(row,0,12,0,toggle);
        pattern.setOnClickListener(v->change(p.mode,p.tone,pattern.isChecked(),p.dynamic));

        LinearLayout footer=a.add(sheet,a.row(),FULL,WRAP,0,0);
        TextView help=a.add(footer,a.text("使用说明与来源",14,p.muted,false),0,WRAP,0,1);
        help.setMinHeight(a.dp(48));
        a.hit(help,0,12,0,()->{dialog.dismiss();a.about();});
        TextView reset=a.add(footer,a.text("恢复默认",14,p.accent,true),WRAP,WRAP,0,0);
        reset.setMinHeight(a.dp(48));
        reset.setPadding(a.dp(10),0,0,0);
        a.hit(reset,0,12,0,()->change(0,Palette.BLUE,false,false));
    }
}
