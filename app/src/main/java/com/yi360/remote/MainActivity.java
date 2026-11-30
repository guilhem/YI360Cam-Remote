package com.yi360.remote;

import android.app.*;
import android.os.*;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import android.net.Uri;
import android.webkit.WebView;
import org.json.JSONObject;
import java.net.*;
import java.io.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
  final String HOST="192.168.42.1";
  final ExecutorService worker=Executors.newSingleThreadExecutor();
  TextView status; VideoView preview; Button recordButton; boolean recording=false;
  int delay=0;
  @Override public void onCreate(Bundle b){super.onCreate(b);
    LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setPadding(18,18,18,18);root.setBackgroundColor(Color.rgb(18,22,30));
    TextView title=new TextView(this);title.setText("YI 360 REMOTE");title.setTextSize(24);title.setTextColor(Color.WHITE);root.addView(title);
    status=new TextView(this);status.setText("Connect phone to camera Wi-Fi (192.168.42.1)");status.setTextColor(Color.LTGRAY);root.addView(status);
    preview=new VideoView(this);root.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
    Button stream=button("Start live preview");root.addView(stream);stream.setOnClickListener(v->startPreview());
    Spinner timer=new Spinner(this);String[] opts={"No delay","5 seconds","10 seconds","30 seconds"};ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,opts);timer.setAdapter(adapter);root.addView(timer);
    timer.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,View v,int pos,long id){delay=new int[]{0,5,10,30}[pos];}});
    Button photo=button("TAKE PHOTO");root.addView(photo);photo.setOnClickListener(v->{status.setText("Photo in "+delay+" seconds...");new Handler(getMainLooper()).postDelayed(()->send(769,"Photo"),delay*1000L);});
    recordButton=button("START VIDEO");root.addView(recordButton);recordButton.setOnClickListener(v->send(recording?514:513,recording?"Stop video":"Start video"));
    Button gallery=button("Open camera gallery");root.addView(gallery);gallery.setOnClickListener(v->{WebView web=new WebView(this);web.getSettings().setJavaScriptEnabled(false);web.loadUrl("http://192.168.42.1/DCIM/");setContentView(web);});
    setContentView(root);
  }
  Button button(String name){Button b=new Button(this);b.setText(name);return b;}
  void startPreview(){status.setText("Opening RTSP preview...");preview.setVideoURI(Uri.parse("rtsp://192.168.42.1/live"));preview.setOnPreparedListener(mp->{mp.start();status.setText("Preview running");});preview.setOnErrorListener((mp,what,extra)->{status.setText("RTSP preview unsupported by this device/player ("+what+")");return true;});preview.start();}
  void send(int cmd,String label){status.setText(label+"...");worker.execute(()->{String result="";try(Socket socket=new Socket()){socket.connect(new InetSocketAddress(HOST,7878),4000);socket.setSoTimeout(5000);InputStream in=socket.getInputStream();OutputStream out=socket.getOutputStream();
    JSONObject auth=new JSONObject();auth.put("msg_id",257);auth.put("token",0);write(out,auth);JSONObject response=readFor(in,257);if(response.optInt("rval",-1)!=0)throw new IOException("Session refused: "+response);
    JSONObject request=new JSONObject();request.put("msg_id",cmd);request.put("token",response.getInt("param"));write(out,request);JSONObject reply=readFor(in,cmd);if(reply.optInt("rval",-1)!=0)throw new IOException("Camera rejected command: "+reply);
    result=label+" accepted";boolean next=cmd==513; if(cmd==513||cmd==514)runOnUiThread(()->{recording=next;recordButton.setText(next?"STOP VIDEO":"START VIDEO");});
  }catch(Exception e){result="Error: "+e.getMessage();}String message=result;runOnUiThread(()->status.setText(message));});}
  void write(OutputStream out,JSONObject obj)throws Exception{out.write((obj.toString()+"\n").getBytes("UTF-8"));out.flush();}
  JSONObject readFor(InputStream in,int msgId)throws Exception{ByteArrayOutputStream line=new ByteArrayOutputStream();long end=System.currentTimeMillis()+5000;while(System.currentTimeMillis()<end){int ch=in.read();if(ch<0)throw new EOFException("Camera disconnected");if(ch==10){if(line.size()>0){JSONObject obj=new JSONObject(line.toString("UTF-8").trim());if(obj.optInt("msg_id",-1)==msgId)return obj;}line.reset();}else if(line.size()<16384)line.write(ch);}throw new IOException("No response for "+msgId);}
  @Override protected void onDestroy(){worker.shutdownNow();preview.stopPlayback();super.onDestroy();}
}
