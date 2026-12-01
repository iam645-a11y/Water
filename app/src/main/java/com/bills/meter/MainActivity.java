package com.bills.meter;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.content.Intent;
import android.net.Uri;
import android.database.Cursor;
import android.provider.ContactsContract;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
  private static final int CONTACT=20, SAVE=21, OPEN=22, EXCEL=23;
  private WebView web;
  private int contactIndex=-1;
  private String pendingBackup="";
  private String pendingExcel="";
  private ValueCallback<Uri[]> uploadCallback;

  @Override public void onCreate(Bundle b){
    super.onCreate(b);
    web=new WebView(this);
    setContentView(web);
    WebSettings s=web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setAllowFileAccess(true);
    web.setWebViewClient(new WebViewClient(){
      @Override public boolean shouldOverrideUrlLoading(WebView view,String url){
        if(url.startsWith("https://wa.me/")||url.startsWith("sms:")){
          try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
          catch(Exception e){toast("لا يوجد تطبيق لفتح الرابط");}
          return true;
        }
        return !url.startsWith("file:///android_asset/");
      }
    });
    web.setWebChromeClient(new WebChromeClient(){
      @Override public boolean onShowFileChooser(WebView w,ValueCallback<Uri[]> callback,FileChooserParams params){
        if(uploadCallback!=null) uploadCallback.onReceiveValue(null);
        uploadCallback=callback;
        try{
          Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
          i.addCategory(Intent.CATEGORY_OPENABLE);
          i.setType("*/*");
          startActivityForResult(i,OPEN);
          return true;
        }catch(Exception e){
          uploadCallback=null;
          return false;
        }
      }
    });
    web.addJavascriptInterface(new Bridge(),"AndroidBridge");
    web.loadUrl("file:///android_asset/index.html");
  }

  private void toast(String t){android.widget.Toast.makeText(this,t,android.widget.Toast.LENGTH_LONG).show();}
  private void js(String script){runOnUiThread(()->web.evaluateJavascript(script,null));}

  private String smsPending;
  private boolean smsRunning=false;
  private void sendSmsBatch(String json){
    if(smsRunning)return;
    if(checkSelfPermission(android.Manifest.permission.SEND_SMS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){smsPending=json;requestPermissions(new String[]{android.Manifest.permission.SEND_SMS},71);return;}
    smsRunning=true;
    try{
      org.json.JSONArray rows=new org.json.JSONArray(json);int n=rows.length();if(n<1||n>100)throw new Exception();
      String[] status=new String[n];java.util.Arrays.fill(status,"unknown");int[] remaining={n};
      android.telephony.SmsManager manager=android.telephony.SmsManager.getDefault();
      for(int i=0;i<n;i++){
        final int idx=i;try{
          org.json.JSONObject row=rows.getJSONObject(i);String phone=row.getString("phone"),body=row.getString("body");
          if(!phone.matches("[+]?[0-9]{7,15}"))throw new Exception();
          java.util.ArrayList<String> parts=manager.divideMessage(body);java.util.ArrayList<android.app.PendingIntent> intents=new java.util.ArrayList<>();
          String action=getPackageName()+".SMS."+java.util.UUID.randomUUID();
          android.content.BroadcastReceiver receiver=new android.content.BroadcastReceiver(){int count=0;boolean ok=true;public void onReceive(android.content.Context c,Intent intent){ok &= getResultCode()==RESULT_OK;if(++count==parts.size()){unregisterReceiver(this);status[idx]=ok?"sent":"unknown";if(--remaining[0]==0)finishSms(status);}}};
          if(android.os.Build.VERSION.SDK_INT>=33)registerReceiver(receiver,new android.content.IntentFilter(action),android.content.Context.RECEIVER_NOT_EXPORTED);else registerReceiver(receiver,new android.content.IntentFilter(action));
          for(int k=0;k<parts.size();k++)intents.add(android.app.PendingIntent.getBroadcast(this,k,new Intent(action).setPackage(getPackageName()),android.app.PendingIntent.FLAG_IMMUTABLE|android.app.PendingIntent.FLAG_ONE_SHOT));
          try{manager.sendMultipartTextMessage(phone,null,parts,intents,null);}catch(Exception e){unregisterReceiver(receiver);throw e;}
        }catch(Exception e){status[idx]="failed";if(--remaining[0]==0)finishSms(status);}
      }
    }catch(Exception e){smsRunning=false;js("bulkSmsResult([])");}
  }
  private void finishSms(String[] status){smsRunning=false;js("bulkSmsResult("+new org.json.JSONArray(java.util.Arrays.asList(status)).toString()+")");}
  @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);if(request==71){String pending=smsPending;smsPending=null;if(pending!=null&&results.length>0&&results[0]==android.content.pm.PackageManager.PERMISSION_GRANTED)sendSmsBatch(pending);else js("bulkSmsResult([])");}}
  public class Bridge {
    @JavascriptInterface public void sendBulkSms(String json){runOnUiThread(()->sendSmsBatch(json));}

    @JavascriptInterface public void exitApp(){runOnUiThread(()->finish());}
    @JavascriptInterface public void printDocument(String title,String json){
      runOnUiThread(()->{try{
        org.json.JSONArray lines=new org.json.JSONArray(json);
        android.print.PrintManager manager=(android.print.PrintManager)getSystemService(PRINT_SERVICE);
        manager.print(title,new android.print.PrintDocumentAdapter(){
          public void onLayout(android.print.PrintAttributes oldA,android.print.PrintAttributes newA,android.os.CancellationSignal cancel,LayoutResultCallback cb,Bundle extras){
            if(cancel.isCanceled()){cb.onLayoutCancelled();return;}
            cb.onLayoutFinished(new android.print.PrintDocumentInfo.Builder("document.pdf").setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(1).build(),true);
          }
          public void onWrite(android.print.PageRange[] pages,android.os.ParcelFileDescriptor dest,android.os.CancellationSignal cancel,WriteResultCallback cb){
            android.graphics.pdf.PdfDocument pdf=new android.graphics.pdf.PdfDocument();
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(dest.getFileDescriptor())){
              if(cancel.isCanceled()){cb.onWriteCancelled();return;}
              android.graphics.pdf.PdfDocument.Page page=pdf.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(595,842,1).create());
              android.graphics.Canvas canvas=page.getCanvas();android.text.TextPaint paint=new android.text.TextPaint(3);paint.setColor(android.graphics.Color.BLACK);paint.setTextSize(20);
              StringBuilder body=new StringBuilder(title).append("\nفواتير الماء والكهرباء\n\n");for(int i=0;i<lines.length();i++)body.append(lines.optString(i)).append("\n\n");
              android.text.StaticLayout layout=android.text.StaticLayout.Builder.obtain(body,0,body.length(),paint,495).setTextDirection(android.text.TextDirectionHeuristics.RTL).setAlignment(android.text.Layout.Alignment.ALIGN_NORMAL).build();canvas.save();canvas.translate(50,55);layout.draw(canvas);canvas.restore();pdf.finishPage(page);pdf.writeTo(out);cb.onWriteFinished(new android.print.PageRange[]{android.print.PageRange.ALL_PAGES});
            }catch(Exception e){cb.onWriteFailed("تعذر إنشاء PDF");}finally{pdf.close();}
          }
        },new android.print.PrintAttributes.Builder().setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4).build());
      }catch(Exception e){toast("تعذر فتح نافذة PDF");}});
    }

    @JavascriptInterface public void saveExcel(String base64){
      runOnUiThread(()->{
        pendingExcel=base64;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        i.putExtra(Intent.EXTRA_TITLE,"yemen-bills.xlsx");
        try{startActivityForResult(i,EXCEL);}catch(Exception e){pendingExcel="";toast("تعذر فتح نافذة حفظ Excel");}
      });
    }

    @JavascriptInterface public void chooseContact(int index){
      contactIndex=index;
      runOnUiThread(()->{
        Intent i=new Intent(Intent.ACTION_PICK,ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
        try{startActivityForResult(i,CONTACT);}catch(Exception e){toast("تعذر فتح جهات الاتصال");}
      });
    }
    @JavascriptInterface public void saveBackup(String json){
      runOnUiThread(()->{
        pendingBackup=json;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE,"yemen-bills-backup.json");
        try{startActivityForResult(i,SAVE);}catch(Exception e){toast("تعذر فتح نافذة الحفظ");}
      });
    }
  }

  @Override protected void onActivityResult(int request,int result,Intent data){
    super.onActivityResult(request,result,data);
    if(request==OPEN){
      if(uploadCallback!=null){
        uploadCallback.onReceiveValue(result==RESULT_OK&&data!=null&&data.getData()!=null?new Uri[]{data.getData()}:null);
        uploadCallback=null;
      }
      return;
    }
    if(result!=RESULT_OK||data==null||data.getData()==null)return;
    Uri uri=data.getData();
    if(request==EXCEL){
      try(OutputStream out=getContentResolver().openOutputStream(uri)){
        if(out==null)throw new Exception("No output stream");
        out.write(android.util.Base64.decode(pendingExcel,android.util.Base64.DEFAULT));
        toast("تم حفظ ملف Excel");
      }catch(Exception e){toast("فشل حفظ Excel");}
      finally{pendingExcel="";}
      return;
    }
    if(request==SAVE){
      try(OutputStream out=getContentResolver().openOutputStream(uri)){
        if(out==null)throw new Exception("No output stream");
        out.write(pendingBackup.getBytes(StandardCharsets.UTF_8));
        toast("تم حفظ النسخة الاحتياطية");
      }catch(Exception e){toast("فشل حفظ النسخة");}
      finally{pendingBackup="";}
      return;
    }
    if(request==CONTACT){
      try(Cursor c=getContentResolver().query(uri,new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,ContactsContract.CommonDataKinds.Phone.NUMBER},null,null,null)){
        if(c!=null&&c.moveToFirst()){
          String name=c.getString(0),phone=c.getString(1);
          js("receiveContact("+contactIndex+","+org.json.JSONObject.quote(name)+","+org.json.JSONObject.quote(phone)+")");
        }
      }catch(Exception e){toast("تعذر قراءة جهة الاتصال");}
    }
  }

  @Override public void onBackPressed(){
    web.evaluateJavascript("if(typeof window.v31Back==='function'){window.v31Back();true;}else{false;}",result->{
      if(!"true".equals(result)) new AlertDialog.Builder(this,android.R.style.Theme_Material_Dialog_Alert)
        .setTitle("تأكيد الخروج").setMessage("هل تريد الخروج من التطبيق؟")
        .setNegativeButton("إلغاء",null).setPositiveButton("خروج",(d,w)->finish()).show();
    });
  }

  @Override protected void onDestroy(){
    if(uploadCallback!=null){uploadCallback.onReceiveValue(null);uploadCallback=null;}
    if(web!=null){web.destroy();web=null;}
    super.onDestroy();
  }
}
