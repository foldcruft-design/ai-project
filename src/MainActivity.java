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
    private final java.util.concurrent.ConcurrentHashMap<Integer,HttpsURLConnection> calls=new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<Integer> canceled=java.util.concurrent.ConcurrentHashMap.newKeySet();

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
            for(Map.Entry<Integer,HttpsURLConnection> call:calls.entrySet()){
                canceled.add(call.getKey());new Thread(call.getValue()::disconnect).start();
            }
        }
        @JavascriptInterface public String getKey(String base){
            try{return new KeyVault(MainActivity.this).get(ApiEndpoint.base(base));}catch(Exception e){return "";}
        }
        @JavascriptInterface public boolean keepKey(String base,String token,boolean keep){
            try{
                KeyVault vault=new KeyVault(MainActivity.this);String address=ApiEndpoint.base(base);
                if(keep)vault.save(address,token);else vault.remove(address);
                return true;
            }catch(Exception e){return false;}
        }
        @JavascriptInterface public void catalog(int id,String base,String token){
            requestApi(id,base,token,null);
        }
        @JavascriptInterface public void ask(int id,String base,String token,String request){
            requestApi(id,base,token,request);
        }
        private void requestApi(int id,String base,String token,String request){
            new Thread(()->{
                HttpsURLConnection client=null;
                boolean catalog=request==null;
                try {
                    String endpoint=ApiEndpoint.base(base)+(catalog?"/models":"/chat/completions");
                    if(token.length()>4096 || token.matches("(?s).*\\s.*"))throw new IOException("Ключ содержит пробелы");
                    client=(HttpsURLConnection)new URL(endpoint).openConnection();
                    calls.put(id,client);
                    client.setConnectTimeout(15000);
                    client.setReadTimeout(120000);
                    client.setInstanceFollowRedirects(false);
                    if(!token.isEmpty())client.setRequestProperty("Authorization","Bearer "+token);
                    client.setRequestProperty("Accept","application/json");
                    if(!catalog){
                        client.setRequestMethod("POST");
                        client.setRequestProperty("Content-Type","application/json; charset=UTF-8");
                        client.setDoOutput(true);
                        try(OutputStream out=client.getOutputStream()){out.write(request.getBytes("UTF-8"));}
                    }
                    int status=client.getResponseCode();
                    if(status!=200)throw new IOException(ApiEndpoint.error(status));
                    JSONObject result;
                    try{result=new JSONObject(read(client.getInputStream(),2097152));}
                    catch(JSONException e){throw new IOException("Сервер вернул не JSON. Проверь Base URL API, а не адрес входа в чат");}
                    String response;
                    if(catalog){
                        JSONArray data=result.optJSONArray("data");
                        if(data==null)data=result.optJSONArray("models");
                        if(data==null)throw new IOException("Нет списка моделей в ответе");
                        JSONArray list=new JSONArray();
                        for(int i=0;i<Math.min(data.length(),1500);i++){
                            JSONObject model=data.optJSONObject(i);
                            String name=model==null?data.optString(i):model.optString("id");
                            if(name.isEmpty()||name.length()>240||name.matches("(?s).*\\s.*"))continue;
                            JSONObject price=model==null?null:model.optJSONObject("pricing");
                            boolean free=price!=null&&price.optDouble("prompt",-1)==0&&price.optDouble("completion",-1)==0;
                            list.put(new JSONObject().put("id",name).put("free",free||name.endsWith(":free")||name.equals("openrouter/free")));
                        }
                        response=list.toString();
                    }else{
                        JSONObject message=result.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
                        Object content=message.opt("content");
                        if(content instanceof JSONArray){
                            StringBuilder combined=new StringBuilder();JSONArray parts=(JSONArray)content;
                            for(int i=0;i<parts.length();i++){JSONObject part=parts.optJSONObject(i);if(part!=null)combined.append(part.optString("text",""));}
                            response=combined.toString();
                        }else response=message.optString("content","");
                        if(response.isEmpty()||"null".equals(response))throw new IOException("Пустой ответ. Выбери модель с текстовым выводом");
                    }
                    if(!canceled.contains(id))deliver(id,true,response,catalog);
                }catch(Exception e){
                    String detail=e instanceof java.net.SocketTimeoutException?"Сервер не ответил вовремя":
                        e instanceof java.net.UnknownHostException?"Не найден сервер. Проверь адрес и интернет":
                        e instanceof javax.net.ssl.SSLException?"Ошибка TLS. Проверь HTTPS и сертификат сервера":
                        e instanceof IllegalArgumentException?String.valueOf(e.getMessage()):e instanceof IOException&&e.getClass()==IOException.class?String.valueOf(e.getMessage()):"Не удалось соединиться с API";
                    // Only local diagnostics; never return a raw server error body or URL.
                    if(!token.isEmpty())detail=detail.replace(token,"[ключ]");
                    if(!canceled.contains(id))deliver(id,false,detail,catalog);
                }
                finally{if(client!=null)client.disconnect();calls.remove(id);canceled.remove(id);}
            }).start();
        }
        private void deliver(int id,boolean ok,String text,boolean catalog){
            if(catalog)ui.post(()->{if(!isDestroyed())ui.evaluateJavascript("catalogAnswer("+id+","+ok+","+JSONObject.quote(text)+")",null);});
            else reply(id,ok,text);
        }
        @JavascriptInterface public void copy(String text){
            runOnUiThread(()->{
                android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(ClipData.newPlainText("Slate",text));
            });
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
