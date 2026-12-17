import android.os.*;
import android.content.*;

import android.provider.Settings;
import java.io.*;

public final class GameTouch {
 static final String KEY="debug_gamemode_value";
 static native int mode(int v);
 static PowerManager power;
 static Handler handler;
 static final File mark=new File("/data/local/tmp/whgame/state/owned");
 static final File stop=new File("/data/local/tmp/whgame/state/stop");
 static boolean owned;
 static int last=-2;
 static void log(String s){System.out.println(SystemClock.elapsedRealtime()+" "+s);System.out.flush();}
 static int signal()throws Exception{
  java.lang.Process p=new ProcessBuilder("/system/bin/cmd","settings","get","global",KEY).start();
  if(!p.waitFor(3,java.util.concurrent.TimeUnit.SECONDS)){p.destroyForcibly();return -1;}
  try(BufferedReader r=new BufferedReader(new InputStreamReader(p.getInputStream()))){
   String s=r.readLine();return "1".equals(s)?1:"0".equals(s)?0:-1;
  }
 }
 static int writeVerified(int target){
  mode(target);
  int consecutive=0;
  for(int i=0;i<15;i++){
   SystemClock.sleep(80);
   int x=mode(-1);
   consecutive=x==target?consecutive+1:0;
   if(consecutive>=3)return x;
  }
  return -1;
 }
 static synchronized void restore() {
  if(!owned&&!mark.exists())return;
  int x=mode(-1);
  if(x==1)x=writeVerified(0);
  log("restore="+x);
  if(x!=0)throw new IllegalStateException("restore failed");
  mark.delete();owned=false;
 }
 static synchronized void update(int s)throws Exception{
  if(s==last)return;
  log("ColorOS="+s+" touch="+mode(-1));
  if(s==1){
   int before=mode(-1);
   if(before==0){
    if(!mark.createNewFile())throw new IOException("stale state");
    owned=true;
    int now=writeVerified(1);
    log("enabled="+now);
    if(now!=1)throw new IOException("enable failed");
   }else if(before!=1)throw new IOException("invalid mode");
  }else restore();
  last=s;
 }
 static void tick(){
  handler.removeCallbacksAndMessages(null);
  try{
   if(stop.exists()){restore();System.exit(0);}
   boolean awake=power.isInteractive();
   update(awake?signal():0);
   handler.postDelayed(GameTouch::tick,awake?2000:4000);
  }catch(Throwable t){t.printStackTrace();restore();System.exit(1);}
 }
 public static void main(String[] args){try{run(args);}catch(Throwable t){t.printStackTrace(System.out);System.exit(1);}}
 static void run(String[] args)throws Exception {
  if(android.os.Process.myUid()!=2000)throw new SecurityException();
  System.load("/data/local/tmp/whgame/libgame.so");
  if(args[0].equals("restore")){restore();return;}
  if(Looper.myLooper()==null)Looper.prepareMainLooper();
  Class<?> at=Class.forName("android.app.ActivityThread");
  Object thread=at.getMethod("systemMain").invoke(null);
  Context ctx=(Context)at.getMethod("getSystemContext").invoke(thread);
  power=ctx.getSystemService(PowerManager.class);
  handler=new Handler(Looper.myLooper());
  log("init signal="+signal()+" touch="+mode(-1));
  if(args[0].equals("read"))return;
  if(args[0].equals("test")){
   if(signal()!=0||mode(-1)!=0||mark.exists())throw new IllegalStateException();
   try{update(1);Thread.sleep(1300);log("verify="+mode(-1));update(0);}
   finally{restore();}
   return;
  }
  if(!args[0].equals("watch")||mark.exists())throw new IllegalStateException();
  tick();Looper.loop();
 }
}
