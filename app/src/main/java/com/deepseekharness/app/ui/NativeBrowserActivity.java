package com.deepseekharness.app.ui;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.SafeBrowsingResponse;
import android.webkit.SslErrorHandler;
import android.net.http.SslError;
import android.webkit.WebChromeClient;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient.FileChooserParams;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.deepseekharness.app.R;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 独立的通用网页浏览器。刻意不复用 WebPreviewActivity：外部网站不得继承 DSH 本机页面的
 * Cookie、鉴权、页面代次或 JS bridge。AI 工具以后通过受控 BrowserController 接入。
 */
public final class NativeBrowserActivity extends AppCompatActivity {
  private static final String PREFS = "dshk_native_browser";
  private static final String KEY_HISTORY = "history";
  private static final int MAX_HISTORY = 200;
  private static final int MAX_TABS = 12;
  private final List<Tab> tabs = new ArrayList<>();
  private LinearLayout tabStrip;
  private FrameLayout webHost;
  private EditText address;
  private ProgressBar progress;
  private TextView title;
  private TextView status;
  private int activeTab;
  private boolean noHistory;
  private static boolean dataDirectoryConfigured;
  private ValueCallback<Uri[]> pendingFileCallback;
  private final ActivityResultLauncher<Intent> filePicker = registerForActivityResult(
      new ActivityResultContracts.StartActivityForResult(), result -> {
        ValueCallback<Uri[]> callback = pendingFileCallback;
        pendingFileCallback = null;
        if (callback == null) return;
        Uri[] values = result.getResultCode() == RESULT_OK && result.getData() != null
            ? FileChooserParams.parseResult(result.getResultCode(), result.getData()) : null;
        callback.onReceiveValue(values);
      });

  private static final class Tab {
    WebView web;
    String lastUrl = "about:blank";
    String pageTitle = "新标签页";
    boolean loading;
  }

  public static void open(Context context) {
    context.startActivity(new Intent(context, NativeBrowserActivity.class));
  }

  @Override protected void onCreate(@Nullable Bundle state) {
    if (!dataDirectoryConfigured) {
      WebView.setDataDirectorySuffix("dshk_native_browser");
      dataDirectoryConfigured = true;
    }
    super.onCreate(state);
    WindowCompat.setDecorFitsSystemWindows(getWindow(), true);
    buildUi();
    if (state != null) {
      noHistory = state.getBoolean("no_history", false);
      ArrayList<String> urls = state.getStringArrayList("tab_urls");
      activeTab = Math.max(0, state.getInt("active_tab", 0));
      if (urls != null && !urls.isEmpty()) {
        for (String url : urls) addTab(url, false);
        activeTab = Math.min(activeTab, tabs.size() - 1);
      }
    }
    if (tabs.isEmpty()) addTab(homeUrl(), false);
    showTab(activeTab);
  }

  private int dp(float value) {
    return Math.round(value * getResources().getDisplayMetrics().density);
  }

  private GradientDrawable shape(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  private TextView button(String text, Runnable action) {
    TextView v = new TextView(this);
    v.setText(text);
    v.setTextSize(15);
    v.setTextColor(Color.rgb(32, 38, 48));
    v.setGravity(Gravity.CENTER);
    v.setMinWidth(dp(42));
    v.setMinHeight(dp(42));
    v.setPadding(dp(8), 0, dp(8), 0);
    v.setBackground(shape(Color.rgb(241, 244, 248), 12));
    v.setOnClickListener(view -> action.run());
    return v;
  }

  private void buildUi() {
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(Color.rgb(250, 251, 253));
    setContentView(root);

    LinearLayout header = new LinearLayout(this);
    header.setGravity(Gravity.CENTER_VERTICAL);
    header.setPadding(dp(10), dp(6), dp(10), dp(6));
    root.addView(header, new LinearLayout.LayoutParams(-1, -2));

    address = new EditText(this);
    address.setSingleLine(true);
    address.setTextSize(14);
    address.setHint("输入网址或搜索内容");
    address.setImeOptions(EditorInfo.IME_ACTION_GO);
    address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
    address.setSelectAllOnFocus(true);
    address.setPadding(dp(12), 0, dp(12), 0);
    address.setBackground(shape(Color.rgb(237, 241, 246), 14));
    header.addView(address, new LinearLayout.LayoutParams(0, dp(44), 1));
    address.setOnEditorActionListener((v, action, event) -> {
      if (action == EditorInfo.IME_ACTION_GO || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
        navigate(address.getText().toString());
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(address.getWindowToken(), 0);
        address.clearFocus();
        return true;
      }
      return false;
    });
    LinearLayout actions = new LinearLayout(this);
    actions.setGravity(Gravity.CENTER_VERTICAL);
    header.addView(actions);
    actions.addView(button("＋", () -> addTab(homeUrl(), true)));
    actions.addView(button("⋮", this::showMenu));

    tabStrip = new LinearLayout(this);
    tabStrip.setOrientation(LinearLayout.HORIZONTAL);
    HorizontalScrollView tabsScroll = new HorizontalScrollView(this);
    tabsScroll.setHorizontalScrollBarEnabled(false);
    tabsScroll.addView(tabStrip);
    root.addView(tabsScroll, new LinearLayout.LayoutParams(-1, dp(42)));

    progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    progress.setMax(100);
    root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));

    webHost = new FrameLayout(this);
    root.addView(webHost, new LinearLayout.LayoutParams(-1, 0, 1));

    LinearLayout toolbar = new LinearLayout(this);
    toolbar.setGravity(Gravity.CENTER);
    toolbar.setPadding(dp(8), dp(5), dp(8), dp(5));
    toolbar.setBackgroundColor(Color.WHITE);
    root.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(54)));
    toolbar.addView(button("‹", this::goBack));
    toolbar.addView(button("›", this::goForward));
    toolbar.addView(button("×", () -> current().web.stopLoading()));
    toolbar.addView(button("↻", () -> current().web.reload()));
    toolbar.addView(button("⌂", () -> navigate(homeUrl())));
    toolbar.addView(button("书签", this::bookmarkCurrent));
    toolbar.addView(button("标签", this::showTabs));

    LinearLayout footer = new LinearLayout(this);
    footer.setPadding(dp(12), 0, dp(12), dp(4));
    footer.setGravity(Gravity.CENTER_VERTICAL);
    root.addView(footer, new LinearLayout.LayoutParams(-1, dp(26)));
    status = new TextView(this);
    status.setTextSize(10);
    status.setTextColor(Color.GRAY);
    footer.addView(status);
  }

  @SuppressLint("SetJavaScriptEnabled")
  private WebView createWebView() {
    WebView web = new WebView(this);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setDatabaseEnabled(false);
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(false);
    s.setJavaScriptCanOpenWindowsAutomatically(false);
    s.setSupportMultipleWindows(false);
    s.setLoadsImagesAutomatically(true);
    s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
    s.setSafeBrowsingEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(true);
    s.setGeolocationEnabled(false);
    s.setBuiltInZoomControls(true);
    s.setDisplayZoomControls(false);
    s.setSupportZoom(true);
    CookieManager cookies = CookieManager.getInstance();
    cookies.setAcceptCookie(true);
    cookies.setAcceptThirdPartyCookies(web, false);

    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        return route(view, request.getUrl().toString(), request.isForMainFrame());
      }
      @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
        return route(view, url, true);
      }
      @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
        Tab tab = findTab(view);
        if (tab != null) { tab.loading = true; tab.lastUrl = url; }
        if (view == current().web) {
          address.setText(url);
          progress.setVisibility(View.VISIBLE);
          status.setText(url != null && url.startsWith("http://") ? "HTTP 明文连接 · 不安全" : "正在加载网页…");
        }
      }
      @Override public void onPageFinished(WebView view, String url) {
        Tab tab = findTab(view);
        if (tab != null) {
          tab.loading = false;
          tab.lastUrl = url;
          String t = view.getTitle();
          if (t != null && !t.trim().isEmpty()) tab.pageTitle = t;
          if (!noHistory) saveHistory(tab.pageTitle, url);
        }
        if (view == current().web) {
          address.setText(url);
          progress.setVisibility(View.GONE);
          status.setText(noHistory ? "临时浏览 · 不保存本地历史" : "网页已加载");
          renderTabs();
        }
      }
      @Override public void onSafeBrowsingHit(WebView view, WebResourceRequest request, int threatType, SafeBrowsingResponse response) {
        response.backToSafety(true);
        Toast.makeText(NativeBrowserActivity.this, "安全浏览已拦截风险网页", Toast.LENGTH_LONG).show();
      }
      @Override public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
        handler.cancel(); // 证书错误绝不提供忽略继续入口
        Toast.makeText(NativeBrowserActivity.this, "HTTPS 证书验证失败，已阻止访问", Toast.LENGTH_LONG).show();
      }
      @Override public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
        if (request.isForMainFrame() && view == current().web) {
          progress.setVisibility(View.GONE);
          status.setText("网页加载失败：" + error.getDescription());
        }
      }
    });
    web.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
      new AlertDialog.Builder(NativeBrowserActivity.this).setTitle("下载文件？")
          .setMessage((contentDisposition == null ? url : contentDisposition) + "\n大小：" + (contentLength < 0 ? "未知" : android.text.format.Formatter.formatShortFileSize(NativeBrowserActivity.this, contentLength)))
          .setPositiveButton("下载", (dialog, which) -> enqueueDownload(url, userAgent, contentDisposition, mimeType))
          .setNegativeButton("取消", null).show();
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
        if (pendingFileCallback != null) pendingFileCallback.onReceiveValue(null);
        pendingFileCallback = callback;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(params.getAcceptTypes() != null && params.getAcceptTypes().length == 1
                && !params.getAcceptTypes()[0].isEmpty() ? params.getAcceptTypes()[0] : "*/*");
        if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { filePicker.launch(pick); } catch (Exception error) { pendingFileCallback = null; callback.onReceiveValue(null); return false; }
        return true;
      }
      @Override public void onProgressChanged(WebView view, int value) {
        if (view == current().web) {
          progress.setProgress(value);
          progress.setVisibility(value >= 100 ? View.GONE : View.VISIBLE);
        }
      }
      @Override public void onReceivedTitle(WebView view, String pageTitle) {
        Tab t = findTab(view);
        if (t != null) { t.pageTitle = pageTitle; if (view == current().web) renderTabs(); }
      }
    });
    return web;
  }

  private boolean route(WebView view, String raw, boolean mainFrame) {
    if (raw == null) return true;
    Uri uri = Uri.parse(raw);
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
    if ("http".equals(scheme) || "https".equals(scheme)) return false;
    if ("about".equals(scheme) && "blank".equals(uri.getLastPathSegment())) return false;
    if (mainFrame && ("mailto".equals(scheme) || "tel".equals(scheme))) {
      try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
      catch (Exception ignored) { Toast.makeText(this, "没有可用的外部应用", Toast.LENGTH_SHORT).show(); }
    }
    return true; // 禁止 file/content/javascript/intent/data 等 scheme
  }

  private String homeUrl() {
    String engine = getSharedPreferences(PREFS, MODE_PRIVATE).getString("engine", "google");
    if ("bing".equals(engine)) return "https://www.bing.com/";
    if ("custom".equals(engine)) {
      String template = getSharedPreferences(PREFS, MODE_PRIVATE).getString("custom_search", "");
      if (template.startsWith("https://") && template.contains("%s")) return template.replace("%s", "");
    }
    return "https://www.google.com/";
  }

  private String resolve(String input) {
    String value = input == null ? "" : input.trim();
    if (value.isEmpty()) return "https://www.google.com/";
    Uri parsed = Uri.parse(value);
    if (("http".equalsIgnoreCase(parsed.getScheme()) || "https".equalsIgnoreCase(parsed.getScheme()))
        && parsed.getHost() != null && parsed.getUserInfo() == null) return value;
    if (!value.contains(" ") && value.matches("(?i)^[a-z0-9.-]+(:[0-9]{1,5})?(/.*)?$") && value.contains("."))
      return "https://" + value;
    try {
      String engine = getSharedPreferences(PREFS, MODE_PRIVATE).getString("engine", "google");
      if ("custom".equals(engine)) {
        String template = getSharedPreferences(PREFS, MODE_PRIVATE).getString("custom_search", "");
        if (template.startsWith("https://") && template.contains("%s"))
          return template.replace("%s", URLEncoder.encode(value, StandardCharsets.UTF_8.name()));
      }
      String base = "bing".equals(engine) ? "https://www.bing.com/search?q=" : "https://www.google.com/search?q=";
      return base + URLEncoder.encode(value, StandardCharsets.UTF_8.name());
    } catch (Exception e) {
      return "https://www.google.com/";
    }
  }

  private void navigate(String value) {
    String url = resolve(value);
    current().web.loadUrl(url);
    current().lastUrl = url;
  }

  private Tab current() { return tabs.get(Math.max(0, Math.min(activeTab, tabs.size() - 1))); }
  private Tab findTab(WebView view) { for (Tab t : tabs) if (t.web == view) return t; return null; }

  private void addTab(String url, boolean focus) {
    if (tabs.size() >= MAX_TABS) {
      Toast.makeText(this, "最多同时打开 " + MAX_TABS + " 个标签页", Toast.LENGTH_SHORT).show();
      return;
    }
    Tab tab = new Tab();
    tab.web = createWebView();
    tabs.add(tab);
    if (focus) activeTab = tabs.size() - 1;
    tab.web.loadUrl(url);
    renderTabs();
    if (focus) showTab(activeTab);
  }

  private void showTab(int index) {
    if (tabs.isEmpty()) return;
    activeTab = Math.max(0, Math.min(index, tabs.size() - 1));
    for (Tab tab : tabs) if (tab.web != current().web) tab.web.onPause();
    webHost.removeAllViews();
    WebView web = current().web;
    web.onResume();
    if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
    webHost.addView(web, new FrameLayout.LayoutParams(-1, -1));
    address.setText(web.getUrl() == null ? "" : web.getUrl());
    title = new TextView(this);
    status.setText(current().loading ? "正在加载网页…" : "就绪");
    progress.setVisibility(current().loading ? View.VISIBLE : View.GONE);
    renderTabs();
  }

  private void renderTabs() {
    if (tabStrip == null) return;
    tabStrip.removeAllViews();
    for (int i = 0; i < tabs.size(); i++) {
      final int index = i;
      Tab tab = tabs.get(i);
      LinearLayout item = new LinearLayout(this);
      item.setGravity(Gravity.CENTER_VERTICAL);
      item.setBackground(shape(i == activeTab ? Color.rgb(224, 234, 248) : Color.rgb(241, 244, 248), 10));
      TextView label = new TextView(this);
      String name = tab.pageTitle == null ? "新标签页" : tab.pageTitle;
      if (name.length() > 14) name = name.substring(0, 14) + "…";
      label.setText((i == activeTab ? "● " : "") + name);
      label.setTextSize(12);
      label.setSingleLine(true);
      label.setGravity(Gravity.CENTER_VERTICAL);
      label.setPadding(dp(10), 0, dp(4), 0);
      label.setOnClickListener(v -> showTab(index));
      item.addView(label, new LinearLayout.LayoutParams(-2, dp(34)));
      TextView close = new TextView(this);
      close.setText("×");
      close.setTextSize(16);
      close.setGravity(Gravity.CENTER);
      close.setMinWidth(dp(30));
      close.setOnClickListener(v -> closeTab(index));
      item.addView(close, new LinearLayout.LayoutParams(dp(30), dp(34)));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(34));
      lp.setMargins(dp(3), dp(3), dp(3), dp(3));
      tabStrip.addView(item, lp);
    }
  }

  private void closeTab(int index) {
    if (tabs.size() == 1) {
      current().web.loadUrl("about:blank");
      current().lastUrl = "about:blank";
      current().pageTitle = "新标签页";
      renderTabs();
      address.setText("");
      return;
    }
    Tab removed = tabs.remove(index);
    removed.web.stopLoading();
    removed.web.loadUrl("about:blank");
    removed.web.destroy();
    if (index < activeTab) activeTab--;
    else if (index == activeTab) activeTab = Math.min(index, tabs.size() - 1);
    showTab(activeTab);
  }

  private void goBack() { if (current().web.canGoBack()) current().web.goBack(); else finish(); }
  private void goForward() { if (current().web.canGoForward()) current().web.goForward(); }

  private void showTabs() {
    String[] labels = new String[tabs.size()];
    for (int i=0;i<tabs.size();i++) labels[i]=(i==activeTab?"✓ ":"")+tabs.get(i).pageTitle+"\n"+tabs.get(i).lastUrl;
    new AlertDialog.Builder(this).setTitle("打开的标签页").setItems(labels,(d,which)->showTab(which))
        .setNeutralButton("新建标签页",(d,w)->addTab("https://www.google.com/",true))
        .setNegativeButton("关闭",null).show();
  }

  private void showMenu() {
    String[] items = {"添加书签","书签","浏览历史","搜索引擎：Google / Bing","不保存历史："+(noHistory?"开启":"关闭"),"复制当前网址","分享当前网页","在外部浏览器打开","清除浏览数据"};
    new AlertDialog.Builder(this).setItems(items,(d,which)->{
      switch(which) {
        case 0: bookmarkCurrent(); break;
        case 1: showBookmarks(); break;
        case 2: showHistory(); break;
        case 3: chooseSearchEngine(); break;
        case 4: toggleNoHistory(); break;
        case 5: copyUrl(); break;
        case 6: shareUrl(); break;
        case 7: externalBrowser(); break;
        case 8: clearData(); break;
      }
    }).show();
  }

  private void bookmarkCurrent() {
    String url=current().web.getUrl(); if(url==null||!url.startsWith("http")) return;
    getSharedPreferences(PREFS,MODE_PRIVATE).edit().putString("bookmark_"+Integer.toHexString(url.hashCode()),current().pageTitle+"\n"+url).apply();
    Toast.makeText(this,"已添加书签",Toast.LENGTH_SHORT).show();
  }
  private void showBookmarks() {
    java.util.Map<String,?> all=getSharedPreferences(PREFS,MODE_PRIVATE).getAll();
    List<String> keys=new ArrayList<>(), labels=new ArrayList<>();
    for(String k:all.keySet()) if(k.startsWith("bookmark_") && all.get(k) instanceof String){keys.add(k);labels.add(((String)all.get(k)).replace("\n"," · "));}
    if(labels.isEmpty()){Toast.makeText(this,"暂无书签",Toast.LENGTH_SHORT).show();return;}
    new AlertDialog.Builder(this).setTitle("书签").setItems(labels.toArray(new String[0]),(d,w)->navigate(((String)all.get(keys.get(w))).split("\n",2)[1])).setNegativeButton("关闭",null).show();
  }
  private void saveHistory(String pageTitle,String url) {
    String entry=System.currentTimeMillis()+"\t"+(pageTitle==null?"":pageTitle.replace("\t"," "))+"\t"+url;
    android.content.SharedPreferences p=getSharedPreferences(PREFS,MODE_PRIVATE);
    java.util.LinkedHashSet<String> set=new java.util.LinkedHashSet<>(p.getStringSet(KEY_HISTORY,new java.util.LinkedHashSet<>()));
    set.removeIf(v->v.endsWith("\t"+url)); set.add(entry);
    while(set.size()>MAX_HISTORY) set.remove(set.iterator().next());
    p.edit().putStringSet(KEY_HISTORY,set).apply();
  }
  private void showHistory() {
    List<String> entries=new ArrayList<>(getSharedPreferences(PREFS,MODE_PRIVATE).getStringSet(KEY_HISTORY,new java.util.LinkedHashSet<>()));
    java.util.Collections.reverse(entries);
    String[] labels=new String[entries.size()];
    for(int i=0;i<entries.size();i++){String[] p=entries.get(i).split("\t",3);labels[i]=p.length==3?p[1]+"\n"+p[2]:entries.get(i);}
    new AlertDialog.Builder(this).setTitle("浏览历史").setItems(labels,(d,w)->{String[] p=entries.get(w).split("\t",3);if(p.length==3)navigate(p[2]);}).setNeutralButton("清除历史",(d,w)->getSharedPreferences(PREFS,MODE_PRIVATE).edit().remove(KEY_HISTORY).apply()).setNegativeButton("关闭",null).show();
  }
  private void chooseSearchEngine() {
    String[] choices = {"Google", "Bing", "自定义 HTTPS 搜索模板"};
    new AlertDialog.Builder(this).setTitle("默认搜索引擎").setItems(choices, (dialog, which) -> {
      if (which == 0 || which == 1) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString("engine", which == 0 ? "google" : "bing").apply();
        Toast.makeText(this, "搜索引擎已更新", Toast.LENGTH_SHORT).show();
      } else {
        EditText template = new EditText(this);
        template.setSingleLine(true);
        template.setHint("https://example.com/search?q=%s");
        template.setText(getSharedPreferences(PREFS, MODE_PRIVATE).getString("custom_search", ""));
        new AlertDialog.Builder(this).setTitle("自定义搜索模板")
            .setMessage("必须使用 HTTPS，并包含 %s 作为搜索词占位符。")
            .setView(template)
            .setPositiveButton("保存", (d, w) -> {
              String value = template.getText().toString().trim();
              Uri uri = Uri.parse(value.replace("%s", "test"));
              if (!value.contains("%s") || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                Toast.makeText(this, "模板无效：必须是 HTTPS URL 且包含 %s", Toast.LENGTH_LONG).show();
                return;
              }
              getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                  .putString("engine", "custom").putString("custom_search", value).apply();
              Toast.makeText(this, "自定义搜索引擎已保存", Toast.LENGTH_SHORT).show();
            }).setNegativeButton("取消", null).show();
      }
    }).show();
  }

  private void toggleNoHistory() {
    new AlertDialog.Builder(this).setTitle("切换历史记录设置？")
        .setMessage("开启后不把新访问记录写入本地历史。Cookie、缓存和网站登录状态仍按普通浏览器规则工作；这不是匿名网络或独立无痕配置文件。")
        .setPositiveButton("切换", (d, w) -> {
          noHistory = !noHistory;
          status.setText(noHistory ? "临时浏览 · 不保存本地历史" : "普通浏览");
        }).setNegativeButton("取消", null).show();
  }

  private void copyUrl() {
    String url=current().web.getUrl(); if(url==null)return;
    ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("URL",url));
    Toast.makeText(this,"链接已复制",Toast.LENGTH_SHORT).show();
  }
  private void shareUrl() {
    String url=current().web.getUrl(); if(url==null)return;
    Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,url);
    startActivity(Intent.createChooser(send,"分享网页"));
  }
  private void externalBrowser() {
    String url=current().web.getUrl(); if(url!=null) try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}catch(Exception ignored){}
  }
  private void clearData() {
    new AlertDialog.Builder(this).setTitle("清除浏览数据").setMessage("清除本应用 WebView 的 Cookie、缓存、历史记录和表单数据？").setPositiveButton("清除",(d,w)->{
      CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush();
      for(Tab t:tabs){t.web.clearCache(true);t.web.clearFormData();t.web.clearHistory();}
      getSharedPreferences(PREFS,MODE_PRIVATE).edit().remove(KEY_HISTORY).apply();
      Toast.makeText(this,"浏览数据已清除",Toast.LENGTH_SHORT).show();
    }).setNegativeButton("取消",null).show();
  }

  /** 受控 AI 浏览代理读取当前标签页；网页文本必须由调用方作为不可信资料交给模型。 */
  public interface PageSnapshotCallback {
    void onSnapshot(String pageTitle, String url, String visibleText);
    void onError(String reason);
  }

  /** 提取当前页可见正文，长度上限 20,000 字符；不注入任何 JS bridge。 */
  public void captureCurrentPageForAi(PageSnapshotCallback callback) {
    if (callback == null) return;
    if (isFinishing() || isDestroyed() || tabs.isEmpty()) {
      callback.onError("浏览器页面不可用");
      return;
    }
    WebView page = current().web;
    String script = "(function(){var b=document.body;return {title:document.title||'',url:location.href,text:b?(b.innerText||b.textContent||'').slice(0,20000):''};})()";
    page.evaluateJavascript(script, raw -> {
      if (isFinishing() || isDestroyed()) {
        callback.onError("浏览器已关闭");
        return;
      }
      try {
        org.json.JSONObject value = new org.json.JSONObject(raw);
        callback.onSnapshot(value.optString("title"), value.optString("url"), value.optString("text"));
      } catch (Exception error) {
        callback.onError("网页内容提取失败");
      }
    });
  }

  private void enqueueDownload(String url, String userAgent, String disposition, String mimeType) {
    try {
      Uri downloadUri = Uri.parse(url);
      String scheme = downloadUri.getScheme();
      if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
        Toast.makeText(this, "仅允许下载 HTTP/HTTPS 文件", Toast.LENGTH_LONG).show();
        return;
      }
      DownloadManager.Request request = new DownloadManager.Request(downloadUri);
      if (mimeType != null && !mimeType.isEmpty()) request.setMimeType(mimeType);
      if (userAgent != null) request.addRequestHeader("User-Agent", userAgent);
      String cookie = CookieManager.getInstance().getCookie(url);
      if (cookie != null) request.addRequestHeader("Cookie", cookie);
      request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
      request.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS,
          android.webkit.URLUtil.guessFileName(url, disposition, mimeType));
      ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(request);
      Toast.makeText(this, "已加入系统下载队列", Toast.LENGTH_SHORT).show();
    } catch (Exception error) {
      Toast.makeText(this, "无法开始下载：" + error.getMessage(), Toast.LENGTH_LONG).show();
    }
  }

  @Override public void onBackPressed() {
    if(current().web.canGoBack()) current().web.goBack(); else super.onBackPressed();
  }
  @Override protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    ArrayList<String> urls=new ArrayList<>(); for(Tab t:tabs) urls.add(t.web.getUrl()==null?t.lastUrl:t.web.getUrl());
    out.putStringArrayList("tab_urls",urls); out.putInt("active_tab",activeTab); out.putBoolean("no_history",noHistory);
  }
  @Override protected void onPause() {
    for (Tab tab : tabs) tab.web.onPause();
    super.onPause();
  }

  @Override protected void onResume() {
    super.onResume();
    if (!tabs.isEmpty()) current().web.onResume();
  }

  @Override protected void onDestroy() {
    if (pendingFileCallback != null) { pendingFileCallback.onReceiveValue(null); pendingFileCallback = null; }
    for(Tab t:tabs){try{t.web.stopLoading();t.web.loadUrl("about:blank");t.web.destroy();}catch(Exception ignored){}}
    tabs.clear(); super.onDestroy();
  }
}
