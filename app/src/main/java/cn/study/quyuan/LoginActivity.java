package cn.study.quyuan;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.CookiePolicy;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class LoginActivity extends Activity {
    private static final String IDS = "ids.qfnu.edu.cn";
    private static final String LIB = "libyy.qfnu.edu.cn";
    private static final String CAS = "http://" + LIB + "/api/cas/cas";
    private static final String LOGIN = "https://" + IDS + "/authserver/login?service=" + Uri.encode(CAS);
    // WebView cookies are process-wide. Only the latest login may update them.
    private static Object owner;
    private final Object attempt = new Object();
    private String originalRevision;
    private WebView w;
    private TextView label;
    private boolean handled, remember, completed;

    @Override public void onCreate(Bundle saved) {
        Palette palette=Palette.read(this);
        setTheme(palette.style());
        super.onCreate(saved);
        palette.bars(getWindow());
        owner = attempt;
        originalRevision = Session.revision(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(palette.bg);
        Button back = new Button(this,null,android.R.attr.borderlessButtonStyle);
        back.setText("返回");
        back.setTextColor(palette.accent);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        label = new TextView(this);
        label.setTextColor(palette.ink);
        label.setText(R.string.school_auth);
        top.addView(label);
        root.addView(top);
        w = new WebView(this);
        root.addView(w,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
        WebSettings settings = w.getSettings();
        // The university's login form requires scripting. No JS bridge, file access or mixed content.
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        w.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w,false);
        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                if (!req.isForMainFrame()) return false;
                return intercept(req.getUrl());
            }
            @Override public void onPageStarted(WebView view,String url,android.graphics.Bitmap icon) {
                if (intercept(Uri.parse(url))) view.stopLoading();
            }
            @Override public void onReceivedError(WebView view,WebResourceRequest req,WebResourceError err) {
                if(req.isForMainFrame() && !handled && current()) showFailure();
            }
        });
        remember = getIntent().getBooleanExtra("remember", false);
        boolean reusable = Session.takeRememberedLogin(this);
        if (remember && reusable) w.loadUrl(LOGIN);
        else startFresh();
    }

    private boolean current() {
        return owner == attempt && !isFinishing() && !isDestroyed()
                && originalRevision.equals(Session.revision(this));
    }

    @Override protected void onResume() {
        super.onResume();
        if (!current()) finish();
    }

    private void startFresh() {
        if (!current()) { finish(); return; }
        handled = true;
        w.stopLoading();
        WebStorage.getInstance().deleteAllData();
        CookieManager.getInstance().removeAllCookies(ignored -> {
            if (!current()) return;
            handled = false;
            label.setText(R.string.school_auth);
            w.setVisibility(View.VISIBLE);
            w.loadUrl(LOGIN);
        });
    }

    static void forgetLogin() {
        owner = null;
        CookieManager.getInstance().removeAllCookies(null);
        WebStorage.getInstance().deleteAllData();
    }

    private boolean intercept(Uri u) {
        if (handled || !current()) return true;
        if ("https".equals(u.getScheme()) && IDS.equals(u.getHost())
                && (u.getPort()==-1 || u.getPort()==443) && u.getUserInfo()==null) return false;
        if (library(u) && "/api/cas/cas".equals(u.getPath())) {
            String ticket = u.getQueryParameter("ticket");
            if (ticket!=null && !ticket.isEmpty() && ticket.length()<8192) {
                handled=true;
                label.setText("正在向图书馆确认登录…");
                w.setVisibility(View.INVISIBLE);
                new Thread(() -> {
                    try {
                        String token = exchange(ticket);
                        runOnUiThread(() -> {
                            if (!current()) return;
                            try {
                                Session.save(this,token,remember);
                                completed = true;
                                setResult(RESULT_OK);
                                finish();
                            } catch(Exception failure) { showFailure(); }
                        });
                    } catch(Exception failure) { runOnUiThread(this::showFailure); }
                }).start();
                return true;
            }
        }
        showFailure();
        return true;
    }

    private static boolean library(Uri u) {
        return LIB.equals(u.getHost()) && u.getUserInfo()==null &&
                (("http".equals(u.getScheme()) && (u.getPort()==-1 || u.getPort()==80)) ||
                 ("https".equals(u.getScheme()) && (u.getPort()==-1 || u.getPort()==443)));
    }

    // Consume only the service ticket issued after the user signs in on the university page.
    private static String exchange(String ticket) throws Exception {
        java.net.CookieManager jar = new java.net.CookieManager(null,CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        String code = null;
        for(int i=0;i<2 && code==null;i++) {
            URL url = new URL(i==0 ? CAS+"?ticket="+Uri.encode(ticket) : CAS);
            HttpURLConnection h = open(url,jar);
            String location;
            try {
                int status = h.getResponseCode();
                if(status<200 || status>=400) throw new IOException();
                jar.put(url.toURI(),h.getHeaderFields());
                location = h.getHeaderField("Location");
            } finally { h.disconnect(); }
            if(location==null) continue;
            Uri u = Uri.parse(new URL(url,location).toExternalForm());
            if (!library(u) || !u.getPath().startsWith("/h5")) continue;
            code = u.getQueryParameter("cas");
            if(code==null && u.getFragment()!=null && u.getFragment().contains("?"))
                code = Uri.parse("https://local/"+u.getFragment()).getQueryParameter("cas");
            if(code!=null && !code.matches("[a-zA-Z0-9_-]{16,128}")) code=null;
        }
        if(code==null || !code.matches("[a-zA-Z0-9_-]{16,128}")) throw new IOException();
        HttpURLConnection h = open(new URL("http://"+LIB+"/api/cas/user"),jar);
        try {
            h.setRequestMethod("POST");
            h.setRequestProperty("Content-Type","application/json");
            h.setDoOutput(true);
            byte[] data = new JSONObject().put("cas",code).toString().getBytes(StandardCharsets.UTF_8);
            h.setFixedLengthStreamingMode(data.length);
            try(OutputStream out=h.getOutputStream()) {out.write(data);}
            if(h.getResponseCode()!=200) throw new IOException();
            try(InputStream in=h.getInputStream()) {
                ByteArrayOutputStream body=new ByteArrayOutputStream();
                byte[] buf=new byte[4096];
                int n;
                while((n=in.read(buf))!=-1) {
                    if(body.size()+n>262144) throw new IOException();
                    body.write(buf,0,n);
                }
                JSONObject response = new JSONObject(body.toString("UTF-8"));
                Library.checkAuthResponse(response, 200);
                if ("403".equals(response.optString("code"))) throw new IOException();
                Object token = response.getJSONObject("member").opt("token");
                if (!(token instanceof String)) throw new IOException();
                return (String) token;
            }
        } finally { h.disconnect(); }
    }

    private static HttpURLConnection open(URL url,java.net.CookieManager jar) throws Exception {
        HttpURLConnection h=(HttpURLConnection)url.openConnection();
        h.setConnectTimeout(9000);
        h.setReadTimeout(12000);
        h.setInstanceFollowRedirects(false);
        h.setUseCaches(false);
        for(Map.Entry<String,List<String>> e:jar.get(url.toURI(),Collections.emptyMap()).entrySet())
            if(!e.getValue().isEmpty()) h.setRequestProperty(e.getKey(),String.join("; ",e.getValue()));
        return h;
    }

    private void showFailure() {
        if (!current()) return;
        handled=true;
        label.setText(R.string.auth_failure);
        new AlertDialog.Builder(this).setTitle("学校登录未完成")
                .setMessage("请检查网络和统一认证页面。学校返回的地址或登录信息不符合预期时，应用会停止登录。")
                .setPositiveButton("重新认证",(d,b)->startFresh())
                .setNegativeButton("返回",(d,b)->finish()).setCancelable(false).show();
    }

    @Override protected void onDestroy() {
        handled = true;
        if(w!=null) {
            w.stopLoading();
            w.clearHistory();
            if (owner == attempt) {
                owner = null;
                w.clearCache(true);
                if (completed && remember && Session.remember(this)) CookieManager.getInstance().flush();
                else CookieManager.getInstance().removeAllCookies(null);
                WebStorage.getInstance().deleteAllData();
            }
            if (w.getParent() instanceof LinearLayout) ((LinearLayout)w.getParent()).removeAllViews();
            w.destroy();
        }
        super.onDestroy();
    }
}
