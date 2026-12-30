package cn.study.quyuan;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

import static cn.study.quyuan.Actions.*;

public class MainActivity extends Activity {
    Palette palette;
    static final int FULL=-1, WRAP=-2;
    static final String[] KINDS={"book","in","out"}, TASKS={"定时预约","自动签到","自动签退"};
    private int page=0, offset=0, roomIndex=0, mode=0;
    private int previousPage=-1, previousRoom=-1, previousMode=-1, previousDay=-1;
    private LocalDate base;
    private String currentRevision;
    private String seat="001";
    private List<Room> list;
    private SharedPreferences prefs;
    private LinearLayout body,root;
    private ScrollView scroll;
    private List<Library.Record> records;
    private JSONObject recentBooking;
    private Runnable afterLogin;
    private boolean busy, foreground, expiryShown;
    private Dialog seatDialog;
    private final Set<Dialog> choices=new HashSet<>();
    private AlertDialog wait;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private String lastPlans="";
    private final Runnable tick=new Runnable(){
        public void run() {
            if(!busy && foreground) {
                syncContext();
                showExpired();
                checkLogin();
                if(page!=0 && !summary().equals(lastPlans) && choices.isEmpty()) {
                    if(page==1 && signed())refresh(null);
                    else render();
                }
            }
            handler.postDelayed(this,3000);
        }
    };

    @Override public void onCreate(Bundle state) {
        palette=Palette.read(this);
        setTheme(palette.style());
        super.onCreate(state);
        palette.bars(getWindow());
        list=rooms(this);
        prefs=getSharedPreferences("selection",MODE_PRIVATE);
        base=today();
        currentRevision=Session.revision(this);
        roomIndex=Math.max(0,Math.min(list.size()-1,prefs.getInt("room",0)));
        mode=Math.max(0,Math.min(2,prefs.getInt("mode",1)));
        seat=prefs.getString("seat","001");
        if(state!=null) {
            page=state.getInt("page",0);
            if(base.toString().equals(state.getString("base")))offset=state.getInt("offset",0)==1?1:0;
            expiryShown=Session.expired(this) && state.getBoolean("expiryShown",false);
        } else if(Plans.OPEN_TASKS.equals(getIntent().getAction()))page=2;
        if(!room().numbers.containsKey(seat)) seat="001";
        if(mode==1 && room().power.isEmpty()) mode=2;
        if(mode==0 && room().numbers.isEmpty()) mode=2;
        render();
    }
    @Override public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page",page);
        out.putString("base",base.toString());
        out.putInt("offset",offset);
        out.putBoolean("expiryShown",expiryShown);
    }
    @Override protected void onResume() {
        super.onResume();
        foreground=true;
        if(palette.dynamic) {
            // The system palette can change while the user is in the wallpaper picker.
            Palette current=Palette.read(this);
            if(current.accent!=palette.accent || current.fill!=palette.fill || current.dark!=palette.dark
                    || current.dynamic!=palette.dynamic) {
                dismissChoices();
                if(seatDialog!=null)seatDialog.dismiss();
                showPalette(current);
            }
        }
        syncContext();
        Plans.restore(this);
        if(page==2) render();
        handler.post(tick);
    }
    // A picker, cached record or confirmation only belongs to one date and account.
    private void syncContext() {
        LocalDate now=today();
        String revision=Session.revision(this);
        boolean changed=!revision.equals(currentRevision);
        if(!changed && now.equals(base))return;
        if(changed){currentRevision=revision;expiryShown=false;}
        if(!now.equals(base)){offset=0;base=now;}
        afterLogin=null;
        records=null;
        dismissChoices();
        if(seatDialog!=null)seatDialog.dismiss();
        render();
    }
    private void checkLogin() {
        if (Session.shouldCheck(this)) {
            Context app=getApplicationContext();
            String revision=Session.revision(app);
            new Thread(()->{
                try { Library.checkSession(Session.get(app)); }
                catch (Library.Expired e) {
                    Session.expire(app,revision);
                    runOnUiThread(this::showExpired);
                } catch (Exception unavailable) { /* Network errors do not invalidate a login. */ }
            }).start();
        }
    }
    @Override protected void onPause() {foreground=false;handler.removeCallbacks(tick);super.onPause();}
    @Override protected void onDestroy() {
        if(wait!=null) wait.dismiss();
        if(seatDialog!=null) seatDialog.dismiss();
        dismissChoices();
        super.onDestroy();
    }
    @Override public void onBackPressed() {if(page!=0) go(0);else super.onBackPressed();}
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if(Plans.OPEN_TASKS.equals(i.getAction())) {
            if(seatDialog!=null)seatDialog.dismiss();
            dismissChoices();
            go(2);
        }
    }
    Room room(){return list.get(roomIndex);}
    String day(){return base.plusDays(offset).toString();}
    boolean signed(){return Session.has(this);}
    void persist() {
        prefs.edit().putInt("room",roomIndex).putInt("mode",mode).putString("seat",seat).remove("day").apply();
    }
    int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    int dim(int x){return x>0?dp(x):x;}
    LinearLayout col(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    LinearLayout row(){LinearLayout v=new LinearLayout(this);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    <T extends View> T add(LinearLayout p,T v,int w,int h,int top,float weight){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dim(w),dim(h),weight);
        lp.topMargin=dp(top);p.addView(v,lp);return v;
    }
    void gap(LinearLayout p,int w){add(p,new Space(this),w,1,0,0);}
    GradientDrawable box(int color,int radius,int stroke){
        GradientDrawable g=new GradientDrawable();g.setCornerRadius(dp(radius));g.setColor(color);
        if(stroke!=0)g.setStroke(dp(1),stroke);
        return g;
    }
    void hit(View v,int bg,int radius,int edge,Runnable run) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(palette.ripple),box(bg,radius,edge),box(palette.surface,radius,0)));
        v.setFocusable(true);
        StudyUI.touch(v);
        v.setOnClickListener(x->{if(!busy)run.run();});
    }
    TextView text(String s,int size,int color,boolean bold) {
        TextView t=new TextView(this);
        t.setText(s);t.setTextSize(TypedValue.COMPLEX_UNIT_SP,size);t.setTextColor(color);
        t.setIncludeFontPadding(false);t.setLineSpacing(dp(2),1);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }
    TextView line(LinearLayout p,String s,int size,int color,boolean bold,int top) {
        return add(p,text(s,size,color,bold),FULL,WRAP,top,0);
    }
    TextView btn(String s,boolean filled,Runnable action) {
        TextView v=text(s,15,filled?palette.onFill:palette.accent,true);
        v.setPadding(dp(10),dp(10),dp(10),dp(10));v.setGravity(Gravity.CENTER);v.setMinHeight(dp(50));
        hit(v,filled?palette.fill:palette.surface,18,filled?0:palette.line,action);
        return v;
    }
    void rule(LinearLayout p,int top){View v=new View(this);v.setBackgroundColor(palette.line);add(p,v,FULL,1,top,0);}
    void info(String title,String s) {track(new AlertDialog.Builder(this,palette.dialog()).setTitle(title).setMessage(s).setPositiveButton("知道了",null).show());}
    void confirm(String title,String s,String ok,Runnable run) {
        track(new AlertDialog.Builder(this,palette.dialog()).setTitle(title).setMessage(s).setPositiveButton(ok,(d,b)->run.run()).setNegativeButton("取消",null).show());
    }
    void track(Dialog d) {
        choices.add(d);
        tintButtons(d);
        d.setOnDismissListener(ignored->choices.remove(d));
    }
    private void tintButtons(Dialog dialog) {
        if(!(dialog instanceof AlertDialog))return;
        AlertDialog d=(AlertDialog)dialog;
        for(int id:new int[]{DialogInterface.BUTTON_POSITIVE,DialogInterface.BUTTON_NEUTRAL,DialogInterface.BUTTON_NEGATIVE}) {
            Button b=d.getButton(id);
            if(b!=null)b.setTextColor(palette.accent);
        }
    }
    void dismissChoices() {
        for(Dialog d:new ArrayList<>(choices))d.dismiss();
        choices.clear();
    }
    void toast(String s) {Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    void go(int p) {page=p;if(page==1 && signed()) refresh(null);else render();}
    private void header(LinearLayout top) {
        boolean shortScreen=getResources().getConfiguration().screenHeightDp<500;
        top.setPadding(dp(20),dp(shortScreen?4:compact()?12:20),dp(16),dp(shortScreen?4:13));
        LinearLayout names=add(top,col(),0,WRAP,0,1);
        String title=page==0?"曲园自习":page==1?"我的预约":"定时任务";
        int width=getResources().getConfiguration().screenWidthDp;
        boolean narrow=width<345 || getResources().getConfiguration().fontScale>1.15f;
        TextView heading=line(names,title,shortScreen||narrow?23:29,palette.ink,true,0);
        heading.setLetterSpacing(.015f);
        if(!shortScreen){
            LinearLayout caption=add(names,row(),FULL,WRAP,4,0);
            View dash=add(caption,new View(this),14,2,0,0);
            dash.setBackground(box(palette.accent,2,0));gap(caption,6);
            String hint=page==0?"曲阜师范大学图书馆":page==1?
                    today().format(DateTimeFormatter.ofPattern("M 月 d 日  E",Locale.CHINA)):"北京时间  ·  单次执行";
            add(caption,text(hint,12,palette.muted,false),0,WRAP,0,1);
        }
        LinearLayout account=add(top,row(),WRAP,48,0,0);
        account.setPadding(dp(narrow?6:12),0,dp(narrow?6:12),0);
        if(!narrow){add(account,StudyUI.icon(this,StudyUI.ACCOUNT,palette.ink),18,18,0,0);gap(account,5);}
        add(account,text(Session.stored(this)?"账号管理":"学校登录",13,palette.ink,true),WRAP,WRAP,0,0);
        hit(account,palette.surface,24,0,()->{if(Session.stored(this))account();else login(null);});
        account.setElevation(dp(1));gap(top,8);
        View help=add(top,StudyUI.icon(this,StudyUI.APPEARANCE,palette.ink),48,48,0,0);
        help.setContentDescription("外观设置");
        help.setPadding(dp(13),dp(13),dp(13),dp(13));
        hit(help,palette.surface,24,0,()->new Appearance(this).show());help.setElevation(dp(1));
    }
    private void navigation() {
        boolean flat=getResources().getConfiguration().screenHeightDp<500;
        LinearLayout outer=add(root,row(),FULL,WRAP,0,0);
        outer.setClipToPadding(false);
        outer.setPadding(dp(18),dp(6),dp(18),dp(flat?6:13));
        outer.setGravity(Gravity.CENTER);
        int width=getResources().getConfiguration().screenWidthDp;
        LinearLayout nav=add(outer,row(),width>526?480:FULL,WRAP,0,0);
        nav.setPadding(dp(5),dp(5),dp(5),dp(5));
        nav.setBackground(box(palette.surface,30,0));nav.setElevation(dp(2));
        for(int i=0;i<3;i++) {
            int k=i;
            boolean selected=k==page;
            LinearLayout cell=add(nav,row(),0,WRAP,0,1);
            cell.setGravity(Gravity.CENTER);
            cell.setMinimumHeight(dp(48));
            hit(cell,selected?palette.soft:0,24,0,()->go(k));
            int ink=selected?palette.accent:palette.muted;
            if(width>=355 && getResources().getConfiguration().fontScale<=1.2f){
                add(cell,StudyUI.icon(this,i,ink),19,19,0,0);gap(cell,5);
            }
            TextView label=add(cell,text(new String[]{"选座","我的预约","定时任务"}[i],13,ink,selected),WRAP,WRAP,0,0);
            label.setGravity(Gravity.CENTER);
            cell.setSelected(selected);
            if(selected && previousPage>=0 && previousPage!=page)
                StudyUI.enter(cell,dp(previousPage<page?-9:9),0);
        }
    }
    void applyPalette(Palette next) {
        next.save(this);
        showPalette(next);
    }
    private void showPalette(Palette next) {
        boolean changeMode=palette.dark!=next.dark;
        palette=next;
        if(changeMode)setTheme(palette.style());
        palette.bars(getWindow());
        render();
    }
    void render() {
        if(page!=1 || records==null)recentBooking=null;
        int y=scroll==null || previousPage!=page ? 0 : scroll.getScrollY();
        root=col();root.setBackground(new StudyUI.Wallpaper(this,palette));
        header(add(root,row(),FULL,WRAP,0,0));
        if(Session.expired(this)) {
            TextView warning=add(root,text("学校登录已失效，点此重新登录  ›",14,palette.warn,true),FULL,WRAP,0,0);
            warning.setPadding(dp(20),dp(12),dp(20),dp(12));
            warning.setMinHeight(dp(48));
            hit(warning,palette.warningBg,0,0,()->login(null));
        }
        scroll=add(root,new ScrollView(this),FULL,0,0,1);
        scroll.setVerticalScrollBarEnabled(false);
        body=col();body.setPadding(dp(18),dp(6),dp(18),dp(15));
        body.setClipToPadding(false);
        int width=getResources().getConfiguration().screenWidthDp;
        scroll.addView(body,new ScrollView.LayoutParams(width>580?dp(570):FULL,WRAP,Gravity.CENTER_HORIZONTAL));
        if(page==0)home();else if(page==1)mine();else tasks();
        navigation();
        setContentView(root);
        ScrollView target=scroll;
        if(y>0)target.post(()->target.scrollTo(0,y));
        if(previousPage!=page)StudyUI.enter(body,previousPage<0?0:dp(previousPage<page?14:-14),dp(6));
        previousPage=page;
        previousRoom=roomIndex;
        previousDay=offset;
        previousMode=mode;
    }
    boolean compact() {return getResources().getConfiguration().screenHeightDp<720;}
    void headline(String title) {line(body,title,14,palette.muted,true,compact()?11:18);}
    LinearLayout card(LinearLayout parent,int top) {
        LinearLayout p=add(parent,col(),FULL,WRAP,top,0);
        p.setBackground(box(palette.surface,22,0));
        p.setElevation(dp(1));
        p.setPadding(dp(17),dp(15),dp(17),dp(15));
        return p;
    }
    TextView opt(String title,boolean selected,Runnable act){
        TextView v=text(title,14,selected?palette.accent:palette.ink,selected);
        v.setGravity(Gravity.CENTER);v.setPadding(dp(4),dp(10),dp(4),dp(10));v.setMinHeight(dp(48));
        hit(v,selected?palette.soft:palette.surface,15,selected?palette.accent:palette.line,act);
        v.setSelected(selected);
        return v;
    }
    String strategy() {return mode==0?"指定 "+seat+" 号":mode==1?"插座优选":"随机空位";}
    void home() {
        boolean small=compact();
        LinearLayout dates=add(body,row(),FULL,WRAP,1,0);
        dates.setBackground(box(palette.surface,22,0));
        dates.setPadding(dp(4),dp(4),dp(4),dp(4));
        for(int i=0;i<=1;i++){
            int j=i;
            if(i>0)gap(dates,4);
            String format=getResources().getConfiguration().fontScale>1.2f?"MM.dd":"MM.dd  E";
            String ds=base.plusDays(i).format(DateTimeFormatter.ofPattern(format,Locale.CHINA));
            TextView day=text((i==0?"今天   ":"明天   ")+ds,14,offset==i?palette.onFill:palette.ink,offset==i);
            day.setGravity(Gravity.CENTER);
            day.setMinHeight(dp(48));
            day.setSelected(offset==i);
            hit(day,offset==i?palette.fill:0,18,0,()->{if(offset!=j){offset=j;render();}});
            add(dates,day,0,WRAP,0,1);
            if(offset==i && previousPage==0 && previousDay!=offset)StudyUI.enter(day,dp(i==1?-16:16),0);
        }

        LinearLayout roomCard=card(body,small?13:19);
        roomCard.setPadding(dp(15),dp(8),dp(15),dp(6));
        LinearLayout place=add(roomCard,row(),FULL,WRAP,0,0);
        hit(place,0,15,0,this::pickRoom);
        LinearLayout desc=add(place,col(),0,WRAP,0,1);
        desc.setPadding(dp(3),dp(8),0,dp(8));
        line(desc,room().building,13,palette.muted,false,0);
        line(desc,room().name,small?20:23,palette.ink,true,5);
        LinearLayout change=add(desc,row(),FULL,WRAP,9,0);
        add(change,text("更换自习室",13,palette.accent,true),WRAP,WRAP,0,0);
        add(change,StudyUI.icon(this,StudyUI.CHEVRON,palette.accent),15,15,0,0);
        int width=getResources().getConfiguration().screenWidthDp;
        int diagramWidth=width>=390?152:width>=350?128:90;
        StudyUI.FloorPlan miniature=add(place,new StudyUI.FloorPlan(this,room(),palette),diagramWidth,small?93:112,0,0);
        hit(miniature,0,15,0,this::openMap);
        miniature.setContentDescription("查看座位图");
        if(previousPage==0 && previousRoom!=roomIndex)StudyUI.enter(miniature,dp(12),dp(-6));
        rule(roomCard,3);
        LinearLayout map=add(roomCard,row(),FULL,WRAP,0,0);
        map.setMinimumHeight(dp(48));hit(map,0,12,0,this::openMap);
        add(map,StudyUI.icon(this,StudyUI.PLAN,palette.accent),19,19,0,0);gap(map,8);
        add(map,text("座位分布图",15,palette.ink,true),0,WRAP,0,1);
        String total=room().positions.isEmpty()?"在线查看":room().positions.size()+" 座";
        add(map,text(total,13,palette.muted,false),WRAP,WRAP,0,0);gap(map,7);
        add(map,StudyUI.icon(this,StudyUI.ARROW,palette.accent),18,18,0,0);

        headline("选座方式");
        LinearLayout modes=add(body,row(),FULL,WRAP,9,0);
        for(int i=0;i<3;i++){
            int m=i;
            if(i>0)gap(modes,8);
            boolean available=i==0?!room().numbers.isEmpty():i==1?!room().power.isEmpty():true;
            boolean selected=mode==i;
            int ink=selected?palette.accent:available?palette.ink:palette.faint;
            LinearLayout tile=add(modes,col(),0,WRAP,0,1);
            tile.setGravity(Gravity.CENTER);
            int py=dp(small?10:14);
            tile.setPadding(dp(2),py,dp(2),py);
            add(tile,StudyUI.icon(this,new int[]{StudyUI.CHAIR,StudyUI.BOLT,StudyUI.SHUFFLE}[i],ink),24,24,0,0);
            TextView label=add(tile,text(new String[]{"指定座位","插座优选","随机空位"}[i],14,ink,selected),WRAP,WRAP,6,0);
            label.setGravity(Gravity.CENTER);
            hit(tile,selected?palette.soft:palette.surface,18,selected?palette.accent:0,()->{
                if(!available){info("暂不支持",m==0?"这间自习室暂无离线座位表。请先查询空位，再从实时结果中指定。":"该自习室暂无插座参考数据，可以选择随机空位。");return;}
                if(m==0){pickSeat();return;}
                if(mode!=m){mode=m;persist();render();}
            });
            tile.setSelected(selected);
            if(selected && previousPage==0 && previousMode!=mode)StudyUI.enter(tile,0,dp(4));
        }
        if(mode==0) {
            add(body,btn("已选 "+seat+" 号     ·     更换座位",false,this::pickSeat),FULL,WRAP,10,0);
        } else {
            String hint=mode==1?"优先匹配 "+room().power.size()+" 个插座参考位，以现场为准。":"从本室空位中随机挑选，确认后再预约。";
            line(body,hint,13,palette.muted,false,10);
        }
        LinearLayout actions=add(body,row(),FULL,WRAP,small?15:23,0);
        homeAction(actions,signed()?"查询空位":"登录并查询空位",StudyUI.SEARCH,true,()->guard(this::query));
        gap(actions,10);
        homeAction(actions,"定时预约",StudyUI.CLOCK,false,()->guard(this::bookLater));
    }
    private void homeAction(LinearLayout parent,String title,int shape,boolean primary,Runnable action){
        LinearLayout button=add(parent,row(),0,WRAP,0,primary?1.5f:1);
        int color=primary?palette.onFill:palette.ink;
        button.setMinimumHeight(dp(54));
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(6),dp(9),dp(6),dp(9));
        hit(button,primary?palette.fill:palette.surface,19,primary?0:palette.line,action);
        if(getResources().getConfiguration().screenWidthDp>=350 && getResources().getConfiguration().fontScale<=1.1f) {
            add(button,StudyUI.icon(this,shape,color),19,19,0,0);
            gap(button,7);
        }
        TextView label=add(button,text(title,15,color,true),WRAP,WRAP,0,0);
        label.setGravity(Gravity.CENTER);
    }
    void pickRoom() {
        ScrollView sw=new ScrollView(this);
        LinearLayout p=col();p.setPadding(dp(20),0,dp(20),dp(10));sw.addView(p);
        AlertDialog d=new AlertDialog.Builder(this,palette.dialog()).setTitle("选择自习室").setView(sw).setNegativeButton("返回",null).create();
        String last="";
        for(int i=0;i<list.size();i++) {
            int pos=i;Room r=list.get(i);
            if(!r.building.equals(last)){line(p,r.building,14,palette.accent,true,15);last=r.building;}
            TextView v=opt(r.name+"   "+(r.numbers.isEmpty()?"在线查询":r.numbers.size()+" 座"),i==roomIndex,()->{
                d.dismiss();
                if(roomIndex!=pos){
                    roomIndex=pos;seat="001";
                    if(mode==0 && r.numbers.isEmpty() || mode==1 && r.power.isEmpty())mode=2;
                    persist();render();
                }
            });
            add(p,v,FULL,WRAP,6,0);
        }
        d.show();track(d);
    }
    void grid(String title,String note,List<String> options,String focus,Consumer<String> action) {
        LinearLayout p=col();p.setPadding(dp(12),dp(10),dp(12),0);
        line(p,note,13,palette.muted,false,0).setPadding(dp(6),0,dp(6),dp(10));
        GridView g=new GridView(this);
        int cols=getResources().getConfiguration().screenWidthDp<370?4:5;
        g.setNumColumns(cols);g.setVerticalSpacing(dp(6));g.setHorizontalSpacing(dp(6));
        g.setAdapter(new BaseAdapter() {
            @Override public int getCount(){return options.size();}
            @Override public String getItem(int i){return options.get(i);}
            @Override public long getItemId(int i){return i;}
            @Override public View getView(int i,View reuse,ViewGroup parent){
                String s=getItem(i);
                TextView t=text(s,14,s.equals(focus)?palette.onAccent:palette.ink,true);
                t.setGravity(Gravity.CENTER);
                t.setLayoutParams(new AbsListView.LayoutParams(FULL,dp(48)));
                if(room().power.contains(s)) {
                    t.setContentDescription(s+" 号，有插座参考");
                    GradientDrawable marker=new GradientDrawable() {
                        private final Paint dot=new Paint(Paint.ANTI_ALIAS_FLAG);
                        @Override public void draw(Canvas canvas) {
                            super.draw(canvas);
                            dot.setColor(s.equals(focus)?palette.onAccent:palette.accent);
                            canvas.drawCircle(getBounds().right-dp(7),dp(7),dp(2),dot);
                        }
                    };
                    marker.setCornerRadius(dp(10));
                    marker.setColor(s.equals(focus)?palette.accent:palette.soft);
                    t.setBackground(marker);
                } else t.setBackground(box(s.equals(focus)?palette.accent:palette.bg,10,0));
                return t;
            }
        });
        add(p,g,FULL,Math.min(412,Math.max(128,getResources().getConfiguration().screenHeightDp-255)),0,0);
        AlertDialog d=new AlertDialog.Builder(this,palette.dialog()).setTitle(title).setView(p).setNegativeButton("返回",null).create();
        g.setOnItemClickListener((par,v,i,id)->{d.dismiss();action.accept(options.get(i));});
        showSeats(d);if(options.contains(focus))g.setSelection(options.indexOf(focus));
    }
    void showSeats(Dialog dialog) {
        seatDialog=dialog;
        dialog.setOnDismissListener(d->{if(seatDialog==dialog)seatDialog=null;});
        dialog.show();
        tintButtons(dialog);
    }
    void chooseSeat(String no) {
        seat=no;mode=0;persist();render();
    }
    void openMap() {
        String focus=mode==0?seat:"";
        if(room().positions.isEmpty()){guard(()->loadMap("any",focus));return;}
        SeatMap.show(this,room(),day(),room().positions,focus,null,
                this::chooseSeat,this::pickSeat,no->guard(()->loadMap("any",no)));
    }
    void loadMap(String strategy,String focus) {
        Room r=room();String date=day();
        network("查询自习室空位…",()->Library.seatRows(Session.get(this),r.area,date),
                rows->liveMap(r,date,rows,strategy,focus));
    }
    void liveMap(Room r,String date,List<Library.Seat> rows,String strategy) {
        liveMap(r,date,rows,strategy,mode==0?seat:"");
    }
    void liveMap(Room r,String date,List<Library.Seat> rows,String strategy,String focus) {
        if(r!=room() || !date.equals(day()) || !today().equals(base) || !signed()){
            info("请重新查询","日期、房间或登录状态有变化。");return;
        }
        Map<String,Library.Seat> options=new TreeMap<>();
        for(Library.Seat s:filter(r,Library.freeSeats(rows),strategy,"")) {
            if(options.put(normalize(s.no),s)!=null){info("座号有重复","请到学校系统核对。");return;}
        }
        List<SeatMapView.Spot> points=SeatMap.layout(r,rows,options);
        String label=("power".equals(strategy)?"插座参考位 · ":"")+options.size()+" 个可选";
        Consumer<String> select=no->{
            if(r!=room() || !date.equals(day()) || !today().equals(base) || !signed()){
                info("请重新查询","日期、房间或登录状态有变化。");return;
            }
            Library.Seat choice=options.get(no);
            if(choice!=null)bookNow(choice,date);
        };
        Consumer<String> numbers=no->{
            if(options.isEmpty()){info("暂无匹配空位",date+"\n"+r.title());return;}
            grid("实时空位",date+" · "+r.name+(points.isEmpty()?"\n暂无完整位置数据，按座号选择。":""),
                    new ArrayList<>(options.keySet()),no,select);
        };
        if(points.isEmpty()){numbers.accept(focus);return;}
        SeatMap.show(this,r,date,points,focus,label,
                select,numbers,no->loadMap(strategy,no));
    }
    void pickSeat() {pickSeat(seat);}
    void pickSeat(String focus) {
        grid("选择座号",room().name+" · 离线座位表，空闲情况需查询"+(room().power.isEmpty()?"":"。带圆点的是插座参考位"),
             new ArrayList<>(room().numbers.keySet()),focus,this::chooseSeat);
    }
    void about() {
        info("cn.study.quyuan".equals(getPackageName())?"曲园自习":"曲园自习 · 预览版","个人学习工具，非学校官方应用。选择日期和自习室后，查询只读取空位，确认后才会预约。默认使用学校返回的首个开放时段。\n\n自动签到、自动签退需在“我的预约”中按记录开启。原项目将自动签到列为违规操作，请遵守馆规，到馆后按要求签到。\n\n学校登录页使用 HTTPS，图书馆接口使用 HTTP，登录凭据及预约信息在传输中可能被读取。请仅在可信网络使用。\n\n改编自 W1ndys / qfnu-library-book，原作 sakurasep，合并 CunchuanHuang 的座位资料。重写安卓界面、登录和定时功能。\nhttps://github.com/w1ndys/qfnu-library-book\nCC BY-NC 4.0 · 署名，非商业使用\nhttps://creativecommons.org/licenses/by-nc/4.0/");
    }
    void guard(Runnable act) {if(signed())act.run();else login(act);}
    void account(){
        String status=Session.expired(this)?"学校登录已失效。":"本机已保存加密登录凭据。";
        status+=Session.remember(this)?"已允许保留学校认证会话。":"未保留学校认证会话。";
        track(new AlertDialog.Builder(this,palette.dialog()).setTitle("账号管理").setMessage(status+"\n\n退出会清除本机登录信息、定时任务和执行记录，不影响学校已有预约。")
                .setPositiveButton("重新登录",(d,b)->login(null))
                .setNeutralButton("退出登录",(d,b)->{
                    Session.clear(this);LoginActivity.forgetLogin();currentRevision=Session.revision(this);records=null;expiryShown=false;render();
                }).setNegativeButton("返回",null).show());
    }
    void login(Runnable next) {
        String msg="请在学校统一认证页自行登录并完成验证。应用不保存学号或密码。为执行定时任务，登录凭据会加密保存在本机，退出即清除。\n\n登录页使用 HTTPS。图书馆使用 HTTP，登录凭据和预约数据可能被同一网络中的人读取。请仅在可信网络继续。";
        if(Session.stored(this)) msg+="\n\n重新登录成功后会清除本机已有任务和历史，请重新设置。取消登录会保留原有任务。";
        LinearLayout content=col();
        content.setPadding(dp(22),dp(10),dp(22),dp(8));
        line(content,msg,14,palette.ink,false,0);
        CheckBox remember=add(content,new CheckBox(this),FULL,WRAP,12,0);
        remember.setText("在这台手机上记住学校登录状态");
        remember.setTextColor(palette.ink);
        remember.setButtonTintList(ColorStateList.valueOf(palette.accent));
        remember.setChecked(Session.remember(this));
        line(content,"仅限个人手机。学校会话有效时可减少重复输入，换账号请取消勾选。",13,palette.muted,false,2);
        ScrollView view=new ScrollView(this);view.addView(content);
        track(new AlertDialog.Builder(this,palette.dialog()).setTitle("学校登录").setView(view).setNegativeButton("取消",null)
                .setPositiveButton("前往登录",(d,b)->{
            afterLogin=next;
            startActivityForResult(new Intent(this,LoginActivity.class).putExtra("remember",remember.isChecked()),10);
        }).show());
    }
    @Override protected void onActivityResult(int req,int result,Intent data) {
        super.onActivityResult(req,result,data);
        if(req!=10)return;
        Runnable next=today().equals(base)?afterLogin:null;
        afterLogin=null;
        syncContext();
        if(result==RESULT_OK){records=null;expiryShown=false;}
        render();
        if(result==RESULT_OK && signed()){
            if(next!=null)next.run();else if(page==1)refresh(null);else toast("登录成功");
        }
    }
    void showExpired() {
        if(!foreground || busy || expiryShown || isFinishing() || isDestroyed() || !Session.expired(this))return;
        expiryShown=true;
        records=null;
        dismissChoices();
        if(seatDialog!=null)seatDialog.dismiss();
        render();
        confirm("学校登录已失效","请重新登录并核对预约。定时任务需要有效登录，已尝试的操作不会自动重发。","重新登录",()->login(null));
    }
    void problem(Exception e) {
        problem(e,"操作未完成");
    }
    void problem(Exception e,String title) {
        if(e instanceof Library.Expired){
            showExpired();
        }else info(title,e.getMessage()==null?"请检查网络，并在学校系统核对预约结果。":e.getMessage());
    }
    <T> void network(String name,Callable<T> work, Consumer<T> done) {
        network(name,"操作未完成",work,done);
    }
    <T> void network(String name,String failureTitle,Callable<T> work, Consumer<T> done) {
        if(busy)return;
        if(!today().equals(base)){syncContext();info("日期已变化","已切换到今天，请重新核对日期。");return;}
        busy=true;
        String revision=Session.revision(this);
        LinearLayout progress=row();
        progress.setPadding(dp(24),dp(27),dp(24),dp(27));
        ProgressBar spinner=add(progress,new ProgressBar(this),30,30,0,0);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(palette.accent));gap(progress,16);
        add(progress,text(name,16,palette.ink,true),0,WRAP,0,1);
        wait=new AlertDialog.Builder(this,palette.dialog()).setView(progress).setCancelable(false).show();
        new Thread(()->{
            try{
                T result=work.call();
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed())return;
                    wait.dismiss();busy=false;
                    if(!revision.equals(Session.revision(this))){syncContext();return;}
                    if(!today().equals(base)){
                        syncContext();
                        info("日期已变化","请重新查询。若刚才提交了操作，请先核对学校预约记录。");return;
                    }
                    if(Session.expired(this)){showExpired();return;}
                    done.accept(result);
                });
            }catch(Exception e){
                if(e instanceof Library.Expired)Session.expire(this,revision);
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed())return;
                    wait.dismiss();busy=false;
                    if(!revision.equals(Session.revision(this))){syncContext();return;}
                    problem(e,failureTitle);
                });
            }
        }).start();
    }
    JSONObject plan(String kind,String title,String date) {
        try{return new JSONObject().put("kind",kind).put("title",title).put("day",date)
                .put("revision",Session.revision(this));}
        catch(Exception unexpected){throw new IllegalStateException(unexpected);}
    }
    JSONObject bookPlan(String date,String strategy,String no) {
        try{
            String s=strategy.equals("one")?no+" 号":strategy.equals("power")?"插座优选":"随机空位";
            return plan("book","预约 · "+room().title()+" · "+s,date).put("area",room().area).put("no",no).put("mode",strategy);
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    void bookLater() {
        JSONObject p=bookPlan(day(),new String[]{"one","power","any"}[mode],seat);
        LocalDate now=today();
        if(offset==1) {
            track(new AlertDialog.Builder(this,palette.dialog()).setTitle("哪天提交预约？").setMessage("目标为 "+day()+" 的座位，提交时间按北京时间计算。")
                .setPositiveButton("今天提交",(d,b)->pickTime(p,now,19,20))
                .setNeutralButton("明天提交",(d,b)->pickTime(p,now.plusDays(1),7,30)).setNegativeButton("返回",null).show());
        } else pickTime(p,now,7,30);
    }
    void query() {
        final Room r=room();final String date=day();
        String method=new String[]{"one","power","any"}[mode];final String wanted=seat;
        network("查询学校实时空位…",()->Library.seatRows(Session.get(this),r.area,date), rows->{
            List<Library.Seat> free=filter(r,Library.freeSeats(rows),method,wanted);
            if(free.isEmpty()){info("暂无匹配空位",date+"\n"+r.title()+"\n请换个日期、房间或选座方式。");return;}
            if(free.size()==1 || mode==0) {if(free.size()>1){info("座号有重复","请到学校系统核对。");return;}bookNow(free.get(0),date);return;}
            track(new AlertDialog.Builder(this,palette.dialog()).setTitle("有 "+free.size()+" 个匹配空位").setMessage(date+"\n"+r.title()+"\n可随机挑选一个，也可手动选择座号。")
                .setPositiveButton("随机挑一个",(d,b)->bookNow(free.get(new Random().nextInt(free.size())),date))
                .setNeutralButton("看图选座",(d,b)->liveMap(r,date,rows,method))
                .setNegativeButton("返回",null).show());
        });
    }
    void bookNow(Library.Seat s,String date) {
        if(!s.available || !signed() || !date.equals(day()) || !base.equals(today())){
            info("请重新查询","座位、日期或登录状态已变化。");return;
        }
        JSONObject p=bookPlan(date,"one",normalize(s.no));
        try{p.put("seatId",s.id).put("segment",s.segment);}catch(Exception e){problem(e);return;}
        confirm("确认预约 "+normalize(s.no)+" 号？",date+"\n"+room().title()+"\n学校首个开放时段。确认时会再查一次空位，座位或时段变化将停止。","提交预约",()->submit(p));
    }
    void submit(JSONObject p) {
        network("正在复核并提交…",()->Actions.execute(getApplicationContext(),p),message->{
            if("book".equals(p.optString("kind"))){
                page=1;
                toast(message);
                refresh(p);
                return;
            }
            records=null;page=1;render();
            track(new AlertDialog.Builder(this,palette.dialog()).setTitle(message).setMessage("请刷新预约记录核对状态。需要自动签到或签退时，可在对应预约上设置。")
                    .setPositiveButton("刷新记录",(d,b)->refresh(null)).setNegativeButton("稍后",null).show());
        });
    }
    void refresh(JSONObject booking) {
        records=null;render();
        network("正在读取预约记录…",booking==null?"预约记录未刷新":"预约成功，记录未刷新",
                ()->Library.records(Session.get(this)),result->{
            if(page!=1)return;
            records=result;
            recentBooking=booking;
            render();
        });
    }
    JSONObject actionPlan(Library.Record r,boolean in) {
        return recordPlan(r,in?"in":"out",in?"签到":"签退");
    }
    JSONObject recordPlan(Library.Record r,String kind,String label) {
        try {
            return plan(kind,label+" · "+r.room+" "+r.no+" 号",r.day)
                    .put("id",r.id).put("room",r.room).put("no",r.no);
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    private void confirmCancellation(Library.Record r,JSONObject target) {
        String detail="日期　"+r.day+"\n房间　"+r.room+"\n座号　"+r.no+" 号\n预约编号　"+r.id;
        track(new AlertDialog.Builder(this,palette.dialog()).setTitle("确认取消这条预约？")
                .setMessage(detail+"\n\n取消后座位将释放，无法撤销。成功后会一并关闭本机这条预约的自动签到和签退。")
                .setNegativeButton("保留预约",null)
                .setPositiveButton("确认取消",(d,b)->{
                    // Discard the old buttons even after a timeout. Re-read before any new action.
                    records=null;render();
                    network("正在核对并取消预约…",()->Actions.execute(getApplicationContext(),target),message->{
                        toast(message+" · "+r.no+" 号");
                        if(page==1)refresh(null);
                    });
                }).show());
    }
    int recordOrder(Library.Record r,String day) {
        if(!r.day.isEmpty() && r.day.compareTo(day)<0) return 3;
        if(!r.active()) return r.status.isEmpty()?2:3;
        if(!r.complete()) return 2;
        return r.day.equals(day)?0:1;
    }
    void mine() {
        lastPlans=summary();
        if(!signed()) {
            LinearLayout p=card(body,6);
            p.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView study=add(p,new ImageView(this),184,136,10,0);
            study.setImageResource(R.drawable.study);
            study.setColorFilter(StudyUI.illustration(palette));
            line(p,"登录后同步预约",21,palette.ink,true,9).setGravity(Gravity.CENTER);
            line(p,"查看或取消预约，办理签到、签退，设置定时任务。",14,palette.muted,false,12).setGravity(Gravity.CENTER);
            add(p,btn("学校登录",true,()->login(()->refresh(null))),FULL,WRAP,16,0);
            return;
        }
        if(recentBooking!=null){
            line(body,"预约成功  ·  "+recentBooking.optString("day")+"  ·  "+recentBooking.optString("no")+" 号",16,palette.accent,true,12);
            line(body,"请核对下方记录。若新预约还没显示，稍后刷新即可，无需重复预约。",13,palette.muted,false,6);
        }
        add(body,btn("刷新预约记录",false,()->refresh(null)),FULL,WRAP,14,0);
        if(records==null){line(body,"请刷新记录，查看学校最新状态。",14,palette.muted,false,20);return;}
        if(records.isEmpty()){line(body,"学校暂未返回预约记录。",14,palette.muted,false,18);return;}
        if(recentBooking==null)line(body,"待签到的预约可按校方规定取消，签到仅限当天。",13,palette.muted,false,12);
        List<Library.Record> copy=new ArrayList<>(records);
        String currentDay=today().toString();
        // A successful booking has no reservation ID. Prioritize its date, never guess the target.
        String bookedDay=recentBooking==null?"":recentBooking.optString("day");
        copy.sort(Comparator.comparingInt(x->{
            int order=recordOrder(x,currentDay);
            return order<2 && x.day.equals(bookedDay)?-1:order;
        }));
        int i=0;
        for(Library.Record r:copy){
            int order=recordOrder(r,currentDay);
            if(order==3 && i++>=10)break;
            LinearLayout p=card(body,14);
            line(p,(r.day.isEmpty()?"日期待核对":r.day)+"    "+r.status,14,palette.accent,true,0);
            line(p,(r.room.isEmpty()?"房间待核对":r.room)+(r.no.isEmpty()?"":"  ·  "+r.no+" 号"),17,palette.ink,true,8);
            if(order==3) continue;
            if(!r.complete()) {
                line(p,"无法确认"+r.missing()+"。请刷新预约记录，仍有缺项时请到学校系统核对。",13,palette.warn,false,8);
                continue;
            }
            boolean in=r.pending();
            JSONObject target=actionPlan(r,in);
            line(p,"预约编号  "+r.id,13,palette.muted,false,5);
            if(currentDay.equals(r.day)){
                String label=in?"签到":"签退";
                add(p,btn("手动"+label+"  ·  "+r.no+" 号",true,()->confirm("确认给 "+r.no+" 号"+label+"？",
                    "日期　"+r.day+"\n房间　"+r.room+"\n座号　"+r.no+" 号\n预约编号　"+r.id+"\n\n"+
                    (in?"请确认本人已到馆。原项目按账号签到，复核后只有这条预约符合条件时才会提交。":"签退会释放座位，确认已离开后再操作。"),"确认"+label,()->submit(target))),FULL,WRAP,12,0);
            } else if(in) {
                line(p,"到预约当天才可手动签到。",13,palette.muted,false,8);
            }
            if(in && (currentDay.equals(r.day) || today().plusDays(1).toString().equals(r.day))) {
                if(r.canCancel()) {
                    JSONObject cancellation=recordPlan(r,"cancel","取消预约");
                    add(p,btn("取消预约",false,()->confirmCancellation(r,cancellation)),FULL,WRAP,8,0);
                } else line(p,"学校当前未开放取消。",13,palette.muted,false,8);
            }
            if(in) toggle(p,r,true);
            toggle(p,r,false);
        }
    }
    JSONObject pending(String kind) {
        for(JSONObject p:Plans.pending(this))if(kind.equals(p.optString("kind")))return p;
        return null;
    }
    void tintSwitch(Switch s){
        int[][] states={{android.R.attr.state_checked},{}};
        s.setThumbTintList(new ColorStateList(states,new int[]{palette.accent,palette.muted}));
        s.setTrackTintList(new ColorStateList(states,new int[]{
                Palette.mix(palette.surface,palette.accent,.45f),palette.line}));
    }
    void toggle(LinearLayout p,Library.Record r,boolean in) {
        JSONObject x=pending(in?"in":"out");
        boolean on=x!=null && r.id.equals(x.optString("id")) && r.day.equals(x.optString("day"));
        Switch s=new Switch(this);s.setTextColor(palette.ink);s.setTextSize(15);
        String label=in?"自动签到":"自动签退";
        s.setText(on?getString(R.string.pending_name,label,stamp(x.optLong("at"))):label);
        s.setChecked(on);
        s.setOnClickListener(v->{
            s.setChecked(on);
            if(on){cancel(x);return;}
            if(x!=null){info("已有同类任务","请先到“定时任务”取消其他预约上的同类任务。");return;}
            pickTime(actionPlan(r,in),LocalDate.parse(r.day),in?8:21,in?0:30);
        });
        tintSwitch(s);s.setMinHeight(dp(54));add(p,s,FULL,WRAP,4,0);
    }
    void pickTime(JSONObject p,LocalDate date,int hour,int minute) {
        LocalDateTime now=LocalDateTime.now(ZONE);
        LocalDateTime initial=date.atTime(hour,minute);
        if(!initial.isAfter(now))initial=now.withSecond(0).withNano(0).plusMinutes(1);
        if(!initial.toLocalDate().equals(date)){info("时间不足","这一天已没有足够时间，请检查预约日期。");return;}
        TimePickerDialog picker=new TimePickerDialog(this,(v,h,m)-> {
            long at=date.atTime(h,m).atZone(ZONE).toInstant().toEpochMilli();
            if(at<=System.currentTimeMillis()){info("时间已过","请选择一个未来的北京时间。");return;}
            try {p.put("at",at);}catch(Exception e){problem(e);return;}
            String kind=p.optString("kind");
            JSONObject other=pending("in".equals(kind)?"out":"in");
            if(!"book".equals(kind) && other!=null && other.optString("day").equals(p.optString("day"))
                    && other.optString("id").equals(p.optString("id"))
                    && ("in".equals(kind)?at>=other.optLong("at"):at<=other.optLong("at"))){
                info("签到与签退时间冲突","签退必须晚于签到。");return;
            }
            String note="in".equals(kind)?"原项目将自动签到列为违规操作。请先确认馆规允许且届时本人在馆，学校要求现场核验时请按要求办理。":
                    "out".equals(kind)?"到时仅对这条使用中的预约签退，签退会释放座位。":"到时按所选方式重新查空位并提交一次。";
            if(!Plans.exact(this))note+="\n\n未开启精确闹钟，可能延迟。请在定时任务页授权。";
            confirm("开启一次性任务？",p.optString("title")+"\n预约日期  "+p.optString("day")+"\n执行时间  "+stamp(at)+"（北京时间）\n\n"+note,"确认开启",()->{
                try{
                    if(!signed() || !today().equals(base))throw new Exception("日期或登录状态有变化，请重新设置。");
                    Plans.schedule(this,p);
                    page=2;render();
                    if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},20);
                }catch(Exception e){problem(e);}
            });
        },initial.getHour(),initial.getMinute(),true);
        picker.setTitle(date+"  北京时间");picker.show();track(picker);
        picker.getButton(DialogInterface.BUTTON_POSITIVE).setText("确定");
        picker.getButton(DialogInterface.BUTTON_NEGATIVE).setText("取消");
    }
    String stamp(long at){
        return Instant.ofEpochMilli(at).atZone(ZONE).format(DateTimeFormatter.ofPattern("MM.dd HH:mm",Locale.CHINA));
    }
    void cancel(JSONObject p){
        confirm("取消这次任务？",p.optString("title")+"\n"+stamp(p.optLong("at"))+"\n只取消手机上的任务，学校预约保持不变。","取消任务",()->{Plans.cancel(this,p.optString("key"));render();});
    }
    String summary(){return Plans.pending(this).toString()+Plans.history(this);}
    void tasks() {
        lastPlans=summary();
        LinearLayout p=card(body,6);
        for(int i=0;i<3;i++) {
            if(i>0)rule(p,6);
            JSONObject x=pending(KINDS[i]);int k=i;
            LinearLayout item=add(p,row(),FULL,WRAP,6,0);
            add(item,StudyUI.icon(this,new int[]{StudyUI.CALENDAR,StudyUI.CHAIR,StudyUI.CLOCK}[i],palette.accent),21,21,0,0);
            gap(item,10);
            add(item,text(TASKS[i],16,palette.ink,true),0,WRAP,0,1);
            TextView action=text(x==null?(i==0?"去选座  ›":"选预约  ›"):"取消任务",14,x==null?palette.accent:palette.warn,true);
            add(item,action,WRAP,48,0,0);
            hit(item,0,10,0,()->{if(x!=null)cancel(x);else go(k==0?0:1);});
            if(x!=null) {
                line(p,stamp(x.optLong("at"))+" 执行",15,palette.accent,true,0);
                line(p,x.optString("title")+"\n预约日期 "+x.optString("day"),13,palette.muted,false,5);
            }
        }
        line(body,"自动签到和签退默认关闭，需在具体预约下设置。登录失效或执行延迟超过 90 秒会停止，请核对结果并遵守到馆要求。",13,palette.muted,false,14);
        if(!Plans.notifications(this)) {
            line(body,"通知已关闭，后台发现登录过期时，手机无法提醒你。",13,palette.warn,false,10);
            add(body,btn("打开通知设置",false,()->{
                try{startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));}
                catch(Exception e){info("请手动开启","请在手机设置中允许曲园自习发送通知。");}
            }),FULL,WRAP,10,0);
        }
        if(!Plans.exact(this) && Build.VERSION.SDK_INT>=31) {
            add(body,btn("允许精确闹钟",false,()->{
                try{startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+getPackageName())));}
                catch(Exception e){info("请到系统设置开启","在应用的特殊权限中允许闹钟和提醒。");}
            }),FULL,WRAP,13,0);
            line(body,"当前闹钟可能延迟。开启后也请允许后台运行，避免省电限制。",13,palette.warn,false,8);
        }else line(body,"已允许精确闹钟，请保持联网并允许后台运行。",13,palette.accent,true,12);
        headline("执行记录");
        add(body,btn("查看或取消预约",false,()->go(1)),FULL,WRAP,10,0);
        List<String> log=Plans.history(this);
        if(log.isEmpty()){
            LinearLayout empty=card(body,10);
            line(empty,"还没有执行记录",15,palette.ink,true,0);
            line(empty,"定时任务的执行时间和结果会显示在这里。",13,palette.muted,false,6);
        }
        for(String s:log)line(card(body,10),s,14,palette.ink,false,0);
    }
}
