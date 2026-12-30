package cn.study.quyuan;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;

/** Immutable, local to the current screen. No Activity or credentials in theme preferences. */
final class Palette {
    static final String[] MODES={"跟随系统","浅色","深色"};
    // Persisted indices 0–4 belong to the original five colours.
    static final int BLUE=5;
    static final String[] COLORS={"黑白","松青","靛蓝","藤紫","玫瑰","淡蓝"};
    static final int[] ORDER={BLUE,0,1,2,3,4};
    private static final int[] DAY={0xff181818,0xff096352,0xff394eb2,0xff7541a0,0xffa83158,0xff205989};
    private static final int[] NIGHT={0xfff6f6f6,0xff85dfc4,0xffaabbff,0xffd5afff,0xffffabc3,0xffa3d3ff};
    private static final int BLUE_FILL=0xffb7deff;
    final int mode, tone;
    final boolean dark, mono, pattern, dynamic;
    final int phoneColor, fill, onFill;
    final int bg, surface, ink, muted, accent, onAccent, soft, line, warn, warningBg, faint, ripple;

    private static SharedPreferences settings(Context c) {
        return c.getSharedPreferences("appearance",Context.MODE_PRIVATE);
    }
    static Palette read(Context c) {
        SharedPreferences p=settings(c);
        return new Palette(c,p.getInt("mode",0),p.getInt("tone",BLUE),
                p.getBoolean("pattern",false),p.getBoolean("dynamic",false));
    }
    void save(Context c) {
        settings(c).edit().putInt("mode",mode).putInt("tone",tone)
                .putBoolean("pattern",pattern).putBoolean("dynamic",dynamic).apply();
    }
    Palette(Context c,int mode,int tone,boolean pattern,boolean followPhone) {
        this.mode=mode>=0 && mode<MODES.length?mode:0;
        this.tone=tone>=0 && tone<COLORS.length?tone:BLUE;
        this.pattern=pattern;
        boolean systemDark=(c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                ==Configuration.UI_MODE_NIGHT_YES;
        dark=this.mode==2 || (this.mode==0 && systemDark);
        int deep=0, light=0;
        if(Build.VERSION.SDK_INT>=31) {
            try {
                deep=c.getColor(android.R.color.system_accent1_600);
                light=c.getColor(android.R.color.system_accent1_200);
            } catch(Resources.NotFoundException missing) { deep=light=0; }
        }
        boolean available=(deep>>>24)==255 && (light>>>24)==255;
        phoneColor=available?readable(dark?light:deep,dark):0;
        dynamic=followPhone && available;
        mono=!dynamic && this.tone==0;
        boolean blue=!dynamic && this.tone==BLUE;
        ink=blue?(dark?0xffebf4ff:0xff132b41):(dark?0xfff6f6f6:0xff151515);
        accent=dynamic?phoneColor:(dark?NIGHT:DAY)[this.tone];
        onAccent=dark?0xff101010:0xffffffff;
        // Broad controls can be pastel. Small text and seat outlines need stronger contrast.
        fill=dynamic?readable(light,true):blue&&!dark?BLUE_FILL:accent;
        onFill=blue?0xff0c3456:dynamic?0xff101010:onAccent;
        bg=blue?(dark?0xff0d151f:0xffecf5ff):
                mix(dark?0xff101010:0xfff6f6f6,accent,mono?0f:dark?.055f:.068f);
        surface=blue?(dark?0xff192432:0xfffdfeff):
                mix(dark?0xff1e1e1e:0xffffffff,accent,mono?0f:dark?.04f:.012f);
        soft=blue?(dark?0xff233b52:0xffdceeff):mix(surface,accent,dark?.14f:mono?.078f:.108f);
        muted=mix(surface,ink,dark?.71f:.68f);
        faint=mix(surface,ink,.53f);
        line=blue?(dark?0xff35485a:0xffc9dff1):mix(surface,ink,dark?.14f:.115f);
        warn=mono?ink:dark?0xffffbd8a:0xff8c400e;
        warningBg=mix(surface,warn,.115f);
        ripple=(accent&0xffffff) | (dark?0x28:0x1c)<<24;
    }

    // Some vendor overlays supply much brighter or darker colours than the nominal shade.
    private static int readable(int color,boolean light) {
        int result=color;
        for(int i=1;i<=10;i++) {
            float value=Color.luminance(result);
            if(light?value>=.46f:value<=.12f)break;
            result=mix(color,light?0xffffffff:0xff000000,i*.1f);
        }
        return result;
    }
    int swatch(int i){return i==BLUE&&!dark?BLUE_FILL:(dark?NIGHT:DAY)[i];}
    int style(){return dark?R.style.AppDark:R.style.AppTheme;}
    int dialog(){return dark?R.style.StudyDarkDialog:R.style.StudyDialog;}
    void bars(Window w){
        if(w==null)return;
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(Build.VERSION.SDK_INT<27?0xff141414:bg);
        View decor=w.getDecorView();
        if(Build.VERSION.SDK_INT>=30) {
            WindowInsetsController controller=w.getInsetsController();
            if(controller!=null) {
                int mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        |WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(dark?0:mask,mask);
                return;
            }
        }
        int light=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if(Build.VERSION.SDK_INT>=27)light|=View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        int flags=decor.getSystemUiVisibility();
        decor.setSystemUiVisibility(dark?flags & ~light:flags | light);
    }
    static int mix(int from,int to,float fraction) {
        int result=0xff000000;
        for(int shift=0;shift<=16;shift+=8){
            int a=(from>>shift)&255, b=(to>>shift)&255;
            result|=Math.round(a+(b-a)*fraction)<<shift;
        }
        return result;
    }
}
