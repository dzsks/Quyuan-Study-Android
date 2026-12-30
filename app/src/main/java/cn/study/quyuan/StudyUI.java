package cn.study.quyuan;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import static cn.study.quyuan.MainActivity.*;

/** Small, native drawing and motion helpers. All distances in the icon grid are 24-unit coordinates. */
final class StudyUI {
    private StudyUI() {}
    static final int MINT=0xffdff2eb;
    static final int CHAIR=0, CALENDAR=1, CLOCK=2, BOLT=3, SHUFFLE=4, ACCOUNT=5,
            INFO=6, BOOK=7, PENCIL=8, STAR=9, PLAN=10, ARROW=11;
    private static final DecelerateInterpolator EASE=new DecelerateInterpolator(1.6f);

    static void touch(View v) {
        if(!ValueAnimator.areAnimatorsEnabled())return;
        StateListAnimator states=new StateListAnimator();
        states.addState(new int[]{android.R.attr.state_pressed},scale(v,.974f,78));
        states.addState(new int[]{},scale(v,1f,155));
        v.setStateListAnimator(states);
    }
    private static AnimatorSet scale(View v,float factor,int ms) {
        AnimatorSet together=new AnimatorSet();
        together.playTogether(ObjectAnimator.ofFloat(v,View.SCALE_X,factor),
                ObjectAnimator.ofFloat(v,View.SCALE_Y,factor));
        together.setDuration(ms);
        together.setInterpolator(EASE);
        return together;
    }
    static void enter(View v,int x,int y) {
        if(!ValueAnimator.areAnimatorsEnabled())return;
        v.setAlpha(.64f);
        v.setTranslationX(x);
        v.setTranslationY(y);
        v.animate().translationX(0).translationY(0).alpha(1f).setDuration(225).setInterpolator(EASE).start();
    }

    static View icon(Context c,int shape,int color) {
        return new View(c) {
            final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path path=new Path();
            @Override protected void onDraw(Canvas canvas) {
                canvas.translate(getPaddingLeft(),getPaddingTop());
                canvas.scale((getWidth()-getPaddingLeft()-getPaddingRight())/24f,
                        (getHeight()-getPaddingTop()-getPaddingBottom())/24f);
                drawGlyph(canvas,p,path,shape,color,1.75f);
            }
        };
    }

    private static void drawGlyph(Canvas c,Paint p,Path path,int shape,int color,float weight) {
        p.setColor(color);
        p.setStrokeWidth(weight);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        path.reset();
        switch(shape) {
            case CHAIR:
                c.drawRoundRect(5,3,19,13,3,3,p);
                c.drawRoundRect(3,13,21,17,1.8f,1.8f,p);
                c.drawLine(6,17,6,21,p);c.drawLine(18,17,18,21,p);break;
            case CALENDAR:
                c.drawRoundRect(3,5,21,21,3,3,p);
                c.drawLine(8,3,8,7,p);c.drawLine(16,3,16,7,p);c.drawLine(3,10,21,10,p);
                path.moveTo(9,15);path.lineTo(11,17);path.lineTo(15,13);break;
            case CLOCK:
                c.drawCircle(12,12,9,p);path.moveTo(12,7);path.lineTo(12,12);path.lineTo(16,14);break;
            case BOLT:
                path.moveTo(14,2);path.lineTo(4,14);path.lineTo(11,14);path.lineTo(10,22);
                path.lineTo(20,10);path.lineTo(13,10);path.close();break;
            case SHUFFLE:
                path.moveTo(3,6);path.cubicTo(12,6,11,18,19,18);path.lineTo(21,18);
                path.moveTo(18,15);path.lineTo(21,18);path.lineTo(18,21);
                path.moveTo(3,18);path.quadTo(7,18,9,15);
                path.moveTo(14,9);path.quadTo(16,6,21,6);
                path.moveTo(18,3);path.lineTo(21,6);path.lineTo(18,9);break;
            case ACCOUNT:
                c.drawCircle(12,7.2f,3.8f,p);path.moveTo(4,20);
                path.cubicTo(4,11.5f,20,11.5f,20,20);break;
            case INFO:
                c.drawCircle(12,12,9,p);c.drawLine(12,11,12,16,p);
                p.setStyle(Paint.Style.FILL);c.drawCircle(12,7.5f,1.1f,p);break;
            case BOOK:
                path.moveTo(12,6);path.quadTo(7,3,2,5);path.lineTo(2,19);
                path.quadTo(7,17,12,20);path.quadTo(17,17,22,19);path.lineTo(22,5);
                path.quadTo(17,3,12,6);path.lineTo(12,20);break;
            case PENCIL:
                path.moveTo(3,21);path.lineTo(5,15);path.lineTo(17,3);path.lineTo(21,7);
                path.lineTo(9,19);path.close();path.moveTo(14,6);path.lineTo(18,10);
                path.moveTo(5,15);path.lineTo(9,19);break;
            case STAR:
                path.moveTo(12,2);path.quadTo(13,11,22,12);path.quadTo(13,13,12,22);
                path.quadTo(11,13,2,12);path.quadTo(11,11,12,2);break;
            case PLAN:
                c.drawRoundRect(3,4,21,20,3,3,p);
                for(int i=8;i<=16;i+=4){c.drawLine(7,i,9,i,p);c.drawLine(13,i,17,i,p);}break;
            case ARROW:
                path.moveTo(5,19);path.lineTo(19,5);path.lineTo(7,5);path.moveTo(19,5);path.lineTo(19,17);break;
        }
        c.drawPath(path,p);
    }

    /** A quiet line pattern, painted once per background draw, with no bitmap scaling. */
    static final class Paper extends android.graphics.drawable.Drawable {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path=new Path();
        private final float density;
        private static final int[] SYMBOLS={BOOK,STAR,PENCIL,CHAIR,STAR,BOOK,CLOCK,PENCIL};
        Paper(Context c){density=c.getResources().getDisplayMetrics().density;}
        @Override protected void onBoundsChange(android.graphics.Rect r) {
            p.setShader(new LinearGradient(0,0,r.width()*.33f,Math.max(r.height(),1),MINT,PAPER,Shader.TileMode.CLAMP));
        }
        private final Paint texture=new Paint(Paint.ANTI_ALIAS_FLAG);
        @Override public void draw(Canvas c) {
            c.drawRect(getBounds(),p);
            int n=0;
            for(int y=26;y*density<getBounds().height();y+=73){
                for(int x=(n%2==0?5:37);x*density<getBounds().width();x+=77){
                    int k=(x/77+3*n)%SYMBOLS.length;
                    float s=density*(SYMBOLS[k]==STAR?.47f:.82f);
                    c.save();c.translate(x*density,y*density);c.scale(s,s);
                    c.rotate(k%2==0?-18:14,12,12);
                    drawGlyph(c,texture,path,SYMBOLS[k],0x0c126252,1.1f);c.restore();
                }
                n++;
            }
        }
        @Override public void setAlpha(int alpha){p.setAlpha(alpha);}
        @Override public void setColorFilter(android.graphics.ColorFilter f){p.setColorFilter(f);}
        @Override public int getOpacity(){return android.graphics.PixelFormat.OPAQUE;}
    }

    /** A stack of floor plans: every dot on the front sheet is a real offline seat. */
    static final class FloorPlan extends View {
        private final Actions.Room room;
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path=new Path();
        private final float minX,minY,scale,left,top;
        FloorPlan(Context c,Actions.Room room) {
            super(c);
            this.room=room;
            float x0=180,y0=100,x1=0,y1=0;
            for(SeatMapView.Spot s:room.positions){
                float x=s.x*SeatMapView.ASPECT;
                x0=Math.min(x0,x);x1=Math.max(x1,x);
                y0=Math.min(y0,s.y);y1=Math.max(y1,s.y);
            }
            minX=x0; minY=y0;
            scale=Math.min(100/Math.max(1,x1-x0),52/Math.max(1,y1-y0));
            left=75-(x1-x0)*scale/2;
            top=57-(y1-y0)*scale/2;
        }
        private void paper(Canvas c,float angle,float x,float y,int color){
            c.save();c.rotate(angle,75,54);
            p.setStyle(Paint.Style.FILL);p.setColor(0x10134334);
            c.drawRoundRect(x+1,y+4,x+118,y+80,8,8,p);
            p.setColor(color);c.drawRoundRect(x,y,x+117,y+76,8,8,p);
            c.restore();
        }
        @Override protected void onDraw(Canvas c) {
            float k=Math.min(getWidth()/150f,getHeight()/112f);
            c.translate((getWidth()-150*k)*.5f,(getHeight()-112*k)*.5f);c.scale(k,k);
            paper(c,8,15,14,0xff77afa1);
            paper(c,1,15,16,0xffc0dcd0);
            paper(c,-7,16,17,0xfffffcf3);
            c.rotate(-7,75,54);
            p.setColor(0xff98b6a9);c.drawRoundRect(24,23,49,25,1,1,p);
            p.setColor(0xffd4ddcd);c.drawRoundRect(53,23,66,25,1,1,p);
            p.setColor(0xffea9258);
            path.reset();path.moveTo(112,16);path.lineTo(121,16);path.lineTo(121,32);
            path.lineTo(116.5f,29);path.lineTo(112,32);path.close();c.drawPath(path,p);
            if(room.positions.isEmpty()){
                c.translate(60,42);c.scale(1.3f,1.3f);
                drawGlyph(c,p,path,PLAN,GREEN,1.4f);return;
            }
            float r=Math.min(2.5f,scale*1.22f);
            for(SeatMapView.Spot s:room.positions){
                float x=left+(s.x*SeatMapView.ASPECT-minX)*scale, y=top+(s.y-minY)*scale;
                p.setColor(s.power?0xff176454:0xff8fac9f);
                c.drawRoundRect(x-r,y-r,x+r,y+r,r*.45f,r*.45f,p);
            }
        }
    }
}
