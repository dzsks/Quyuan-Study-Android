package cn.study.quyuan;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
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
    private WebView w;
    private TextView label;
    private boolean handled, remember;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Button back = new Button(this,null,android.R.attr.borderlessButtonStyle);
        back.setText("返回");
        back.setOnClickListener(v -> finish());
        top.addView(back);
        label = new TextView(this);
        label.setTextColor(Color.rgb(10,83,64));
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
                if(req.isForMainFrame() && !handled) showFailure();
            }
        });
        remember = getIntent().getBooleanExtra("remember", false);
        if (remember && Session.remember(this)) w.loadUrl(LOGIN);
        else startFresh();
    }

    private void startFresh() {
        WebStorage.getInstance().deleteAllData();
        CookieManager.getInstance().removeAllCookies(ignored -> {
            if (isFinishing() || isDestroyed()) return;
            handled = false;
            label.setText(R.string.school_auth);
            w.setVisibility(View.VISIBLE);
            w.loadUrl(LOGIN);
        });
    }

    static void forgetLogin() {
        CookieManager.getInstance().removeAllCookies(null);
        WebStorage.getInstance().deleteAllData();
    }

    private boolean intercept(Uri u) {
        if (handled) return true;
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
                            if (isFinishing() || isDestroyed()) return;
                            try {
                                Session.save(this,token,remember);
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
                return new JSONObject(body.toString("UTF-8")).getJSONObject("member").getString("token");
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
        if(isFinishing() || isDestroyed()) return;
        handled=true;
        label.setText(R.string.auth_failure);
        new AlertDialog.Builder(this).setTitle("学校登录未完成")
                .setMessage("请检查网络和统一认证页面。学校返回的地址或登录信息不符合预期时，应用会停止登录。")
                .setPositiveButton("重新认证",(d,b)->startFresh())
                .setNegativeButton("返回",(d,b)->finish()).setCancelable(false).show();
    }

    @Override protected void onDestroy() {
        if(w!=null) {
            w.stopLoading();
            w.clearHistory();
            w.clearCache(true);
            w.destroy();
            if (remember && Session.remember(this)) CookieManager.getInstance().flush();
            else CookieManager.getInstance().removeAllCookies(null);
            WebStorage.getInstance().deleteAllData();
        }
        super.onDestroy();
    }
}
