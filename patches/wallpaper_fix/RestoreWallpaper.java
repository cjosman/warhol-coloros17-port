import android.os.IBinder;
import android.content.ComponentName;
import java.lang.reflect.Method;
public final class RestoreWallpaper {
 public static void main(String[] args) throws Exception {
  IBinder binder=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"wallpaper");
  Class<?> api=Class.forName("android.app.IWallpaperManager");
  Object service=Class.forName("android.app.IWallpaperManager$Stub").getMethod("asInterface",IBinder.class).invoke(null,binder);

  if(args.length==0)return;
  ComponentName selected=ComponentName.unflattenFromString(args[0]);
  if(selected==null||!selected.getPackageName().equals("com.heytap.colorfulengine"))throw new IllegalArgumentException();
  for(Method method:api.getMethods()){
   if(!method.getName().equals("setWallpaperComponentChecked"))continue;
   Class<?>[] p=method.getParameterTypes();
   if(p.length==4&&p[0].getName().equals("android.app.wallpaper.WallpaperDescription")&&p[1]==String.class){
    Class<?> builder=Class.forName("android.app.wallpaper.WallpaperDescription$Builder");
    Object description=builder.getConstructor().newInstance();
    builder.getMethod("setComponent",ComponentName.class).invoke(description,selected);
    method.invoke(service,builder.getMethod("build").invoke(description),"android",3,0);
    return;
   }
  }
  throw new IllegalStateException("Unsupported wallpaper interface");
 }
}


