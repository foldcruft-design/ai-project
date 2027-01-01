package dev.foldcruft.slate;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.webkit.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.zip.*;
import java.io.*;
import java.net.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

public final class MainActivity extends Activity {
    private static final String ORIGIN="https://slate.invalid/";
    private WebView ui;
    private JSONObject archive;
    private volatile HttpsURLConnection connection;

    private void fitWindow(Window window, ViewGroup container) {
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT < 30) return;
        window.setDecorFitsSystemWindows(false);
        container.setOnApplyWindowInsetsListener((view,insets)->{
            android.graphics.Insets bars=insets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets ime=insets.getInsets(WindowInsets.Type.ime());
            view.setPadding(Math.max(bars.left,ime.left),bars.top,
                Math.max(bars.right,ime.right),Math.max(bars.bottom,ime.bottom));
            return WindowInsets.CONSUMED;
        });
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui=new WebView(this);
        ui.setBackgroundColor(0xff101112);
        // A WebView owns its scrolling surface. Insets belong to the outer layout.
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(0xff101214);
        root.addView(ui,new FrameLayout.LayoutParams(-1,-1));
        fitWindow(getWindow(),root);
        setContentView(root);
        root.post(root::requestApplyInsets);
        WebSettings settings=ui.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setTextZoom(100);
        ui.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest request){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest req){
                String url=req.getUrl().toString();
                if (url.startsWith(ORIGIN)) {
                    String path=url.substring(ORIGIN.length());
                    if (path.matches("[A-Za-z0-9_./-]+") && !path.contains("..")) try {
                        String type=path.endsWith(".js")?"application/javascript":
                            path.endsWith(".css")?"text/css":path.endsWith(".html")?"text/html":
                            path.endsWith(".woff2")?"font/woff2":path.endsWith(".wasm")?"application/wasm":"application/octet-stream";
                        return new WebResourceResponse(type,type.startsWith("text") || type.endsWith("javascript")?"UTF-8":null,
                            getAssets().open(path));
                    } catch(IOException ignored) {}
                }
                return new WebResourceResponse("text/plain","utf-8",403,"Forbidden",null,new ByteArrayInputStream(new byte[0]));
            }
        });
        ui.addJavascriptInterface(new Host(),"Slate");
        ui.loadUrl(ORIGIN+"index.html");
    }
    private void reply(int id,boolean ok,String text) {
        ui.post(()->{if(!isDestroyed())ui.evaluateJavascript("answer("+id+","+ok+","+JSONObject.quote(text)+")",null);});
    }
    private void toast(String text){runOnUiThread(()->Toast.makeText(this,text,Toast.LENGTH_LONG).show());}
    private static String read(InputStream input,int limit) throws IOException {
        try(InputStream in=input; ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];
            int n;
            while((n=in.read(buf))!=-1) {
                if(out.size()+n>limit)throw new IOException("Слишком большой файл или ответ");
                out.write(buf,0,n);
            }
            return out.toString("UTF-8");
        }
    }
    public final class Host {
        @JavascriptInterface public void cancel(){
            final HttpsURLConnection current=connection;
            if(current!=null)new Thread(current::disconnect).start();
        }
        @JavascriptInterface public void ask(int id,String provider,String token,String request){
            new Thread(()->{
                HttpsURLConnection client=null;
                try {
                    String endpoint;
                    switch(provider){
                        case "OpenAI": endpoint="https://api.openai.com/v1/chat/completions";break;
                        case "DeepSeek": endpoint="https://api.deepseek.com/chat/completions";break;
                        case "OpenRouter": endpoint="https://openrouter.ai/api/v1/chat/completions";break;
                        default:throw new IOException("Неизвестный сервис");
                    }
                    client=(HttpsURLConnection)new URL(endpoint).openConnection();
                    connection=client;
                    client.setConnectTimeout(15000);
                    client.setReadTimeout(100000);
                    client.setInstanceFollowRedirects(false);
                    client.setRequestMethod("POST");
                    client.setRequestProperty("Content-Type","application/json");
                    client.setRequestProperty("Authorization","Bearer "+token);
                    client.setDoOutput(true);
                    try(OutputStream out=client.getOutputStream()){out.write(request.getBytes("UTF-8"));}
                    int status=client.getResponseCode();
                    if(status!=200)throw new IOException("HTTP "+status+" · Проверь ключ, модель и лимиты сервиса");
                    String result=new JSONObject(read(client.getInputStream(),524288)).getJSONArray("choices")
                        .getJSONObject(0).getJSONObject("message").getString("content");
                    reply(id,true,result);
                }catch(Exception e){reply(id,false,e instanceof IOException?String.valueOf(e.getMessage()):"Не удалось прочитать ответ модели");}
                finally {if(client!=null)client.disconnect();if(connection==client)connection=null;}
            }).start();
        }
        @JavascriptInterface public void exportZip(String name,String json){
            runOnUiThread(()->{
                try {
                    archive=new JSONObject(json);
                    Intent save=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip")
                        .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,name+".zip");
                    startActivityForResult(save,1);
                }catch(Exception e){toast("Не удалось открыть выбор папки");}
            });
        }
        @JavascriptInterface public void importZip(){
            runOnUiThread(()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE),3));
        }
        @JavascriptInterface public void importText(){
            runOnUiThread(()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),2));
        }
        // Preview never receives the privileged bridge or storage of the editor.
        @JavascriptInterface public void preview(String html){
            runOnUiThread(()->{
                Dialog panel=new Dialog(MainActivity.this,android.R.style.Theme_Material_NoActionBar);
                LinearLayout layout=new LinearLayout(MainActivity.this);
                layout.setOrientation(LinearLayout.VERTICAL);
                Button back=new Button(MainActivity.this);
                back.setText("Закрыть предпросмотр");
                back.setOnClickListener(v->panel.dismiss());
                layout.addView(back);
                WebView web=new WebView(MainActivity.this);
                web.getSettings().setAllowFileAccess(false);
                web.getSettings().setAllowContentAccess(false);
                web.getSettings().setBlockNetworkLoads(true);
                web.getSettings().setJavaScriptEnabled(true);
                web.setWebViewClient(new WebViewClient(){
                    @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return true;}
                });
                layout.addView(web,new LinearLayout.LayoutParams(-1,0,1));
                fitWindow(panel.getWindow(),layout);
                panel.setContentView(layout);
                panel.setOnDismissListener(d->{layout.removeView(web);web.destroy();});
                panel.show();
                String policy="<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; form-action 'none'; base-uri 'none'\">";
                web.loadDataWithBaseURL(null,policy+html,"text/html","UTF-8",null);
            });
        }
    }
    @Override protected void onActivityResult(int code,int status,Intent data){
        super.onActivityResult(code,status,data);
        if(status!=RESULT_OK || data==null || data.getData()==null)return;
        Uri uri=data.getData();
        if(!"content".equals(uri.getScheme()))return;
        final JSONObject files=archive;
        new Thread(()->{
            try {
                if(code==1 && files!=null){
                    try(ZipOutputStream zip=new ZipOutputStream(getContentResolver().openOutputStream(uri))){
                        Iterator<String> names=files.keys();
                        while(names.hasNext()){
                            String name=names.next();
                            if(name.startsWith("/") || name.contains("..") || name.contains("\\"))throw new IOException();
                            zip.putNextEntry(new ZipEntry(name));
                            zip.write(files.getString(name).getBytes("UTF-8"));
                            zip.closeEntry();
                        }
                    }
                    toast("ZIP сохранён");
                }else if(code==3){
                    JSONObject project=new JSONObject(ProjectZip.decode(getContentResolver().openInputStream(uri)));
                    String json=JSONObject.quote(project.toString());
                    ui.post(()->ui.evaluateJavascript("importProject(JSON.parse("+json+"))",null));
                }else if(code==2){
                    String source=read(getContentResolver().openInputStream(uri),100000);
                    if(source.indexOf(0)>=0)throw new IOException();
                    ui.post(()->ui.evaluateJavascript("importSource("+JSONObject.quote(source)+")",null));
                }
            }catch(Exception e){toast(code==3?"Проверь ZIP. Нужны текстовые файлы UTF-8, до 60 файлов":"Ошибка файла. Для импорта нужен текст UTF-8 до 100 КБ");}
        }).start();
    }
    @Override public void onBackPressed(){
        ui.evaluateJavascript("back()",value->{if(!"true".equals(value))moveTaskToBack(true);});
    }
    @Override public void onDestroy(){
        new Host().cancel();
        ui.destroy();
        super.onDestroy();
    }
}
