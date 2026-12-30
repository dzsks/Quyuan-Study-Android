package cn.study.quyuan;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;
import android.view.View;
import android.view.Window;

/** Immutable, local to the current screen. No Activity or credentials in theme preferences. */
final class Palette {
    static final String[] MODES={"跟随系统","浅色","深色"};
    static final String[] COLORS={"黑白","松青","靛蓝","藤紫","玫瑰"};
    private static final int[] DAY={0xff181818,0xff096352,0xff394eb2,0xff7541a0,0xffa83158};
    private static final int[] NIGHT={0xfff6f6f6,0xff85dfc4,0xffaabbff,0xffd5afff,0xffffabc3};
    final int mode, tone;
    final boolean dark, mono, pattern;
    final int bg, surface, ink, muted, accent, onAccent, soft, line, warn, warningBg, faint, ripple;

    private static SharedPreferences settings(Context c) {
        return c.getSharedPreferences("appearance",Context.MODE_PRIVATE);
    }
    static Palette read(Context c) {
        SharedPreferences p=settings(c);
        return new Palette(c,p.getInt("mode",0),p.getInt("tone",0),p.getBoolean("pattern",false));
    }
    void save(Context c) {
        settings(c).edit().putInt("mode",mode).putInt("tone",tone).putBoolean("pattern",pattern).apply();
    }
    Palette(Context c,int mode,int tone,boolean pattern) {
        this.mode=mode>=0 && mode<MODES.length?mode:0;
        this.tone=tone>=0 && tone<COLORS.length?tone:0;
        this.pattern=pattern;
        boolean systemDark=(c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                ==Configuration.UI_MODE_NIGHT_YES;
        dark=this.mode==2 || (this.mode==0 && systemDark);
        mono=this.tone==0;
        ink=dark?0xfff6f6f6:0xff151515;
        accent=swatch(this.tone);
        onAccent=dark?0xff101010:0xffffffff;
        bg=mix(dark?0xff101010:0xfff6f6f6,accent,mono?0f:dark?.045f:.068f);
        surface=mix(dark?0xff1e1e1e:0xffffffff,accent,mono?0f:dark?.04f:.012f);
        soft=mix(surface,accent,dark?.14f:mono?.078f:.108f);
        muted=mix(surface,ink,dark?.71f:.68f);
        faint=mix(surface,ink,.53f);
        line=mix(surface,ink,dark?.14f:.115f);
        warn=mono?ink:dark?0xffffbd8a:0xff8c400e;
        warningBg=mix(surface,warn,.115f);
        ripple=(accent&0xffffff) | (dark?0x28:0x1c)<<24;
    }

    int swatch(int i){return (dark?NIGHT:DAY)[i];}
    int style(){return dark?R.style.AppDark:R.style.AppTheme;}
    int dialog(){return dark?R.style.StudyDarkDialog:R.style.StudyDialog;}
    void bars(Window w){
        if(w==null)return;
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(Build.VERSION.SDK_INT<27?0xff141414:bg);
        View decor=w.getDecorView();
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
