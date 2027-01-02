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
    private void reply(int id,boolean ok,String text,int status,String hint,JSONObject meta) {
        ui.post(()->{if(!isDestroyed())ui.evaluateJavascript("answer("+id+","+ok+","+JSONObject.quote(text)+","+status+","+JSONObject.quote(hint)+","+(meta==null?"{}":meta.toString())+")",null);});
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
        @JavascriptInterface public String getProfileKey(String id,String base){
            try{return new KeyVault(MainActivity.this).get(ApiEndpoint.profileSlot(id,base));}catch(Exception e){return "";}
        }
        @JavascriptInterface public boolean keepProfileKey(String id,String base,String token,boolean keep){
            try{
                KeyVault vault=new KeyVault(MainActivity.this);
                String slot=ApiEndpoint.profileSlot(id,base);
                if(keep&&!token.isEmpty())vault.save(slot,token);else vault.remove(slot);
                return true;
            }catch(Exception e){return false;}
        }
        @JavascriptInterface public void fetchResource(int id,String rawUrl){
            new Thread(()->{
                HttpsURLConnection c=null;
                boolean ok=false;
                String result;
                try{
                    URL url=NetEndpoint.url(rawUrl);
                    c=(HttpsURLConnection)url.openConnection(Proxy.NO_PROXY);
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(12000);
                    c.setReadTimeout(12000);
                    c.setRequestMethod("GET");
                    c.setRequestProperty("Accept","text/plain, text/html, application/json");
                    int status=c.getResponseCode();
                    if(status!=200)throw new IOException("HTTPS "+status+" (перенаправления отключены)");
                    String type=c.getContentType();
                    if(type==null || !(type.startsWith("text/")||type.startsWith("application/json")))
                        throw new IOException("Поддерживаются только текстовые документы");
                    result=read(c.getInputStream(),65536);
                    if(result.indexOf(0)>=0)throw new IOException("Двоичный ответ запрещён");
                    ok=true;
                }catch(Exception e){result="Загрузка не выполнена: "+e.getMessage();}
                finally{if(c!=null)c.disconnect();}
                final boolean success=ok;final String value=result;
                ui.post(()->{if(!isDestroyed())ui.evaluateJavascript("networkAnswer("+id+","+success+","+JSONObject.quote(value)+")",null);});
            }).start();
        }
        @JavascriptInterface public void catalog(int id,String base,String token){
            requestApi(id,base,token,null);
        }
        @JavascriptInterface public void ask(int id,String base,String token,String request){
            requestApi(id,base,token,request);
        }
        private String field(JSONObject obj,String name) {
            Object value=obj==null?null:obj.opt(name);
            return value instanceof String || value instanceof Number ? String.valueOf(value) : "";
        }
        private void usageCount(JSONObject target,String key,JSONObject source,String... names){
            if(source==null)return;
            for(String name:names){
                try{
                    Object value=source.opt(name);
                    if(value==null||JSONObject.NULL.equals(value))continue;
                    long count=Long.parseLong(String.valueOf(value));
                    // A very large reported count is still a reason to stop, not to ignore it.
                    if(count>=0){target.put(key,Math.min(count,1000000000L));return;}
                }catch(Exception ignored){}
            }
        }
        private JSONObject usageMeta(JSONObject response){
            JSONObject meta=new JSONObject();
            JSONObject usage=response==null?null:response.optJSONObject("usage");
            if(usage==null)return meta;
            usageCount(meta,"prompt",usage,"prompt_tokens","input_tokens");
            usageCount(meta,"completion",usage,"completion_tokens","output_tokens");
            usageCount(meta,"total",usage,"total_tokens");
            JSONObject details=usage.optJSONObject("completion_tokens_details");
            usageCount(meta,"reasoning",details,"reasoning_tokens");
            if(!meta.has("reasoning"))usageCount(meta,"reasoning",usage,"reasoning_tokens");
            return meta;
        }
        private void diagnose(int id,int http,JSONObject result,String plain,String token,boolean catalog){
            JSONObject error=result==null?null:result.optJSONObject("error");
            JSONObject info=error==null?result:error;
            String code=field(info,"code"), type=field(info,"type"), param=field(info,"param");
            String message=field(info,"message");
            if(message.isEmpty())message=field(info,"detail");
            if(message.isEmpty())message=field(info,"error");
            if(message.isEmpty()&&error!=null)message=field(result,"message");
            // FastAPI-style validation arrays: keep only the first short description and its field.
            if(message.isEmpty()&&info!=null){
                JSONArray validation=info.optJSONArray("detail");
                JSONObject first=validation==null?null:validation.optJSONObject(0);
                if(first!=null){
                    message=field(first,"msg");
                    if(type.isEmpty())type=field(first,"type");
                    JSONArray loc=first.optJSONArray("loc");
                    if(param.isEmpty()&&loc!=null){
                        StringBuilder path=new StringBuilder();
                        for(int i=0;i<Math.min(loc.length(),6);i++){
                            String part=loc.optString(i);
                            if(part.matches("[A-Za-z0-9_-]{1,60}")){if(path.length()>0)path.append(".");path.append(part);}
                        }
                        param=path.toString();
                    }
                }
            }
            if(message.isEmpty()&&plain!=null&&plain.length()<=1000&&!plain.trim().startsWith("<")&&!plain.trim().startsWith("{"))message=plain;
            if(code.isEmpty())code=type;
            // Some gateways send error objects with status 200.
            int status=http;
            if(http>=200 && http<300){
                status=0;
                for(String candidate:new String[]{code,field(info,"status"),field(result,"status")}){
                    try{int n=Integer.parseInt(candidate);if(n>=400&&n<=599){status=n;break;}}catch(NumberFormatException ignored){}
                }
                if(status==0 && (code.equals("invalid_request_error")||code.equals("invalid_request")))status=400;
            }
            status=ApiEndpoint.embeddedStatus(code+" "+type,status);
            String hint=ApiEndpoint.formatHint(status,code+" "+type,param,message);
            String detail=ApiEndpoint.error(status);
            String safeCode=ApiEndpoint.safeDiagnostic(code,token), safeParam=ApiEndpoint.safeDiagnostic(param,token);
            String safeMessage=ApiEndpoint.safeDiagnostic(message,token);
            if(!safeCode.isEmpty()&&!safeCode.equals(String.valueOf(status)))detail+=" · "+safeCode;
            if(!safeParam.isEmpty())detail+=" · параметр "+safeParam;
            if(status!=402&&!safeMessage.isEmpty())detail+="\nСервер: "+safeMessage;
            deliver(id,false,detail,catalog,status,catalog?"":hint,usageMeta(result));
        }
        private void requestApi(int id,String base,String token,String request){
            new Thread(()->{
                HttpsURLConnection client=null;
                boolean catalog=request==null;
                JSONObject meta=new JSONObject();
                try {
                    String endpoint=ApiEndpoint.base(base)+(catalog?"/models":"/chat/completions");
                    if(!catalog){
                        JSONObject payload=new JSONObject(request);
                        boolean max=payload.has("max_tokens"), completionMax=payload.has("max_completion_tokens");
                        long cap=payload.optLong(max?"max_tokens":"max_completion_tokens",-1);
                        if(max==completionMax || cap<1 || cap>16384 || request.getBytes("UTF-8").length>192*1024)
                            throw new IllegalArgumentException("Запрос заблокирован защитой расхода: отсутствует допустимый лимит или превышен размер контекста");
                    }
                    if(token.length()>4096 || token.matches("(?s).*\\s.*"))throw new IOException("Ключ содержит пробелы");
                    client=(HttpsURLConnection)new URL(endpoint).openConnection();
                    calls.put(id,client);
                    client.setConnectTimeout(15000);
                    client.setReadTimeout(180000);
                    client.setInstanceFollowRedirects(false);
                    if(!token.isEmpty())client.setRequestProperty("Authorization","Bearer "+token);
                    client.setRequestProperty("Accept","application/json");
                    if(!catalog){
                        byte[] payload=request.getBytes("UTF-8");
                        client.setRequestMethod("POST");
                        client.setRequestProperty("Content-Type","application/json; charset=UTF-8");
                        client.setDoOutput(true);
                        client.setFixedLengthStreamingMode(payload.length);
                        try(OutputStream out=client.getOutputStream()){out.write(payload);}
                    }
                    int status=client.getResponseCode();
                    if(status<200||status>=300){
                        JSONObject error=null;
                        String plain="";
                        InputStream errors=client.getErrorStream();
                        if(errors!=null)try{plain=read(errors,32768);error=new JSONObject(plain);}catch(Exception ignored){}
                        diagnose(id,status,error,plain,token,catalog);
                        return;
                    }
                    JSONObject result;
                    try{result=new JSONObject(read(client.getInputStream(),2097152));}
                    catch(JSONException e){throw new IOException("Сервер вернул не JSON. Проверь Base URL API, а не адрес входа в чат");}
                    if(result.has("error")&&!result.isNull("error")&&!Boolean.FALSE.equals(result.opt("error"))&&!"".equals(result.opt("error"))){
                        diagnose(id,status,result,"",token,catalog);
                        return;
                    }
                    String response, responseHint="";
                    meta=usageMeta(result);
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
                        JSONArray choices=result.optJSONArray("choices");
                        JSONObject choice=choices==null?null:choices.optJSONObject(0);
                        if(choice==null)throw new IOException("В ответе API нет choices. Проверь совместимость с Chat Completions");
                        String reason=field(choice,"finish_reason");
                        if(reason.isEmpty())reason=field(choice,"stop_reason");
                        String finish=reason.toLowerCase(Locale.ROOT);
                        if("length".equals(finish)||"max_tokens".equals(finish)||"max_output_tokens".equals(finish))responseHint="truncated";
                        if("content_filter".equals(finish)||"safety".equals(finish)||"refusal".equals(finish))throw new IOException("Сервер остановил ответ из-за ограничения содержимого");
                        JSONObject message=choice.optJSONObject("message");
                        if(message!=null&&!field(message,"refusal").isEmpty())throw new IOException("Модель отказалась отвечать");
                        Object content=message==null?null:message.opt("content");
                        if(content instanceof JSONArray){
                            StringBuilder combined=new StringBuilder();JSONArray parts=(JSONArray)content;
                            for(int i=0;i<parts.length();i++){
                                Object part=parts.opt(i);
                                if(part instanceof String)combined.append(part);
                                else if(part instanceof JSONObject){
                                    Object value=((JSONObject)part).opt("text");
                                    if(value instanceof String)combined.append(value);
                                    else if(value instanceof JSONObject)combined.append(field((JSONObject)value,"value"));
                                }
                            }
                            response=combined.toString();
                        }else if(content instanceof String)response=(String)content;
                        else response=field(choice,"text");
                        if(response.trim().isEmpty()||"null".equals(response.trim())){
                            if("truncated".equals(responseHint)){deliver(id,true,"",catalog,status,responseHint,meta);return;}
                            if(message!=null&&!field(message,"refusal").isEmpty())throw new IOException("Модель отказалась отвечать");
                            throw new IOException("API вернул пустой текст. Выбери модель с текстовым выводом");
                        }
                    }
                    deliver(id,true,response,catalog,status,responseHint,meta);
                }catch(Exception e){
                    String detail=e instanceof java.net.SocketTimeoutException?"Сервер не ответил вовремя":
                        e instanceof java.net.UnknownHostException?"Не найден сервер. Проверь адрес и интернет":
                        e instanceof javax.net.ssl.SSLException?"Ошибка TLS. Проверь HTTPS и сертификат сервера":
                        e instanceof IllegalArgumentException?String.valueOf(e.getMessage()):e instanceof IOException&&e.getClass()==IOException.class?String.valueOf(e.getMessage()):"Не удалось соединиться с API";
                    deliver(id,false,ApiEndpoint.safeDiagnostic(detail,token),catalog,0,"",meta);
                }
                finally{if(client!=null)client.disconnect();calls.remove(id);canceled.remove(id);}
            }).start();
        }
        private void deliver(int id,boolean ok,String text,boolean catalog,int status,String hint){
            deliver(id,ok,text,catalog,status,hint,null);
        }
        private void deliver(int id,boolean ok,String text,boolean catalog,int status,String hint,JSONObject meta){
            if(canceled.contains(id))return;
            if(catalog)ui.post(()->{if(!isDestroyed())ui.evaluateJavascript("catalogAnswer("+id+","+ok+","+JSONObject.quote(text)+")",null);});
            else reply(id,ok,text,status,hint,meta);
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
