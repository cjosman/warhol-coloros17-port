#include <jni.h>
#include <dlfcn.h>

static int (*getMode)(int,int);
static int (*setMode)(int,int,int);

static int ensureInit() {
 if(!getMode){
  auto h=dlopen("libtouchfeatureutils.so",RTLD_NOW);
  if(!h)return -10;
  auto wait=(void(*)())dlsym(h,"_ZN7android18ITouchFeatureUtils23waitTouchFeatureServiceEv");
  auto get=(int(*)(int,int))dlsym(h,"_ZN7android18ITouchFeatureUtils17getTouchModeValueEii");
  setMode=(int(*)(int,int,int))dlsym(h,"_ZN7android18ITouchFeatureUtils12setModeValueEiii");
  if(!wait||!get||!setMode)return -11;
  wait();getMode=get;
 }
 return 0;
}

extern "C" JNIEXPORT jint JNICALL Java_GameTouch_mode(JNIEnv*,jclass,jint v) {
 int rc = ensureInit();
 if(rc!=0) return rc;
 if(v==0||v==1) setMode(0,0,v);
 return getMode(0,0);
}

extern "C" JNIEXPORT jint JNICALL Java_GameTouch_modeEx(JNIEnv*,jclass,jint modeId,jint v) {
 int rc = ensureInit();
 if(rc!=0) return rc;
 // Never allow touching FOD mode (10) from bridge
 if(modeId == 10) return -12;
 if(v >= 0) setMode(0, modeId, v);
 return getMode(0, modeId);
}
