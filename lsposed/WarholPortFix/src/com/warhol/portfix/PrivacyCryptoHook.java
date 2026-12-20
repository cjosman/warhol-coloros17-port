package com.warhol.portfix;

import android.app.Application;
import android.content.ContentResolver;
import android.provider.Settings;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Software RPMB emulator for ColorOS Privacy Password (Private Safe / App Lock)
 * on Xiaomi 17T Pro (warhol), where OPPO's vendor.oplus.hardware.cryptoeng.ICryptoeng
 * HAL is absent.
 *
 * Intercepts CryptoEngManager.cryptoEngCommand(byte[]) for CE_CMD_PMS_* (4001..4007)
 * in com.android.settings and com.oplus.safecenter, performing real SHA-256 verification
 * and persisting state in Settings.Secure ("warhol_pms_rpmb_state_v1").
 */
public class PrivacyCryptoHook implements IXposedHookLoadPackage {
    private static final String TAG = "[WarholPortFix.Privacy] ";
    private static final String SECURE_KEY = "warhol_pms_rpmb_state_v1";

    // MethodType codes
    private static final int CE_CMD_PMS_ENROLL = 4001;
    private static final int CE_CMD_PMS_VERIFY = 4002;
    private static final int CE_CMD_PMS_MODIFY = 4003;
    private static final int CE_CMD_PMS_DELETE = 4004;
    private static final int CE_CMD_PMS_GET_INFO = 4005;
    private static final int CE_CMD_PMS_REQUEST_ENCRYPT_DATA = 4006;
    private static final int CE_CMD_PMS_RESET_ALL_DATA = 4007;

    // MethodParamType codes
    private static final int PMS_TYPE_T = 201;
    private static final int PMS_PWD_INFO_T = 202;
    private static final int PMS_SECURE_INFO_BUFFER_T = 203;
    private static final int PMS_VERIFY_TYPE_T = 204;
    private static final int PMS_VERIFY_BUFFER_T = 205;
    private static final int PMS_CHALLENGE_T = 206;
    private static final int PMS_INFO_TYPE_T = 207;
    private static final int PMS_INFO_BUFFER_T = 208;
    private static final int PMS_HANDLER_T = 209;
    private static final int PMS_PWD_TYPE_T = 210;
    private static final int PMS_PWD_RETRY_COUNT_LEFT_T = 211;
    private static final int PMS_PWD_LOCK_TIME_LEFT_T = 212;
    private static final int PMS_COMMON_BUFFER0_T = 213;
    private static final int PMS_HIDE_EMAIL_T = 217;
    private static final int PMS_ENC_BUFFER_T = 218;
    private static final int PMS_SECURE_QUESTION_RETRY_COUNT_LEFT_T = 219;
    private static final int PMS_SECURE_QUESTION_LOCK_TIME_LEFT_T = 220;

    // Verify / Info types
    private static final int VERIFY_USE_PWD = 1;
    private static final int VERIFY_USE_SECURE_QUESTION = 2;
    private static final int VERIFY_USE_EMAIL = 4;
    private static final int VERIFY_USE_EMAIL_EX1 = 10;

    private static final SecureRandom RNG = new SecureRandom();
    private static final Object LOCK = new Object();

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        String pkg = lpparam.packageName;
        if (!"com.android.settings".equals(pkg)
                && !"com.oplus.safecenter".equals(pkg)
                && !"com.android.systemui".equals(pkg)) {
            return;
        }

        ClassLoader cl = lpparam.classLoader;
        Class<?> ceMgr = XposedHelpers.findClassIfExists(
                "com.oplus.hardware.cryptoeng.CryptoEngManager", cl);
        if (ceMgr == null) {
            return;
        }

        XposedBridge.hookAllMethods(ceMgr, "cryptoEngCommand", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof byte[])) {
                    return;
                }
                byte[] cmd = (byte[]) param.args[0];
                if (cmd.length < 12) return;
                try {
                    int methodType = readIntBE(cmd, 0);
                    if (methodType < CE_CMD_PMS_ENROLL || methodType > CE_CMD_PMS_RESET_ALL_DATA) {
                        return; // Not a PMS privacy password command; leave untouched
                    }
                    byte[] response = handlePmsCommand(methodType, cmd);
                    if (response != null) {
                        param.setResult(response);
                    }
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "cryptoEngCommand error: " + t);
                }
            }
        });
        XposedBridge.log(TAG + "Hooked CryptoEngManager.cryptoEngCommand in " + pkg);
    }

    private static byte[] handlePmsCommand(int methodType, byte[] cmd) throws Exception {
        synchronized (LOCK) {
            Map<Integer, byte[]> params = parseRequestParams(cmd);
            int sysType = getIntParam(params, PMS_TYPE_T, 1);
            String key = "sys_" + sysType;
            JSONObject root = loadRoot();

            switch (methodType) {
                case CE_CMD_PMS_ENROLL: {
                    int pwdType = getIntParam(params, PMS_PWD_TYPE_T, 0);
                    byte[] pwdHash = params.get(PMS_PWD_INFO_T);
                    if (pwdType <= 0 || pwdHash == null || pwdHash.length == 0) {
                        return buildResponse(methodType, 1, null);
                    }
                    byte[] handler = new byte[8];
                    RNG.nextBytes(handler);
                    handler[0] |= 0x01; // guarantee non-zero

                    byte[] answerHash = null;
                    String emailPart1 = "";
                    String emailPart2 = "";
                    byte[] secBuf = params.get(PMS_SECURE_INFO_BUFFER_T);
                    if (secBuf != null && secBuf.length >= 8) {
                        int off = 0;
                        while (off + 8 <= secBuf.length) {
                            int infoType = readIntBE(secBuf, off);
                            int dataLen = readIntBE(secBuf, off + 4);
                            off += 8;
                            // Each entry in savePassword/savePasswordWithEmail has a fixed 32-byte payload slot
                            int slotLen = (infoType == VERIFY_USE_SECURE_QUESTION
                                    || infoType == VERIFY_USE_EMAIL
                                    || infoType == VERIFY_USE_EMAIL_EX1) ? 32 : dataLen;
                            if (slotLen <= 0 || off + slotLen > secBuf.length) break;
                            int validLen = Math.min(dataLen, slotLen);
                            if (infoType == VERIFY_USE_SECURE_QUESTION && validLen > 0) {
                                answerHash = new byte[validLen];
                                System.arraycopy(secBuf, off, answerHash, 0, validLen);
                            } else if (infoType == VERIFY_USE_EMAIL && validLen > 0) {
                                emailPart1 = new String(secBuf, off, validLen, StandardCharsets.UTF_8);
                            } else if (infoType == VERIFY_USE_EMAIL_EX1 && validLen > 0) {
                                emailPart2 = new String(secBuf, off, validLen, StandardCharsets.UTF_8);
                            }
                            off += slotLen;
                        }
                    }

                    JSONObject entry = new JSONObject();
                    entry.put("pwdType", pwdType);
                    entry.put("pwdHash", Base64.encodeToString(pwdHash, Base64.NO_WRAP));
                    entry.put("handler", Base64.encodeToString(handler, Base64.NO_WRAP));
                    if (answerHash != null) {
                        entry.put("answerHash", Base64.encodeToString(answerHash, Base64.NO_WRAP));
                    }
                    String email = emailPart1 + emailPart2;
                    if (!email.isEmpty()) {
                        entry.put("email", email);
                    }
                    root.put(key, entry);
                    saveRoot(root);
                    XposedBridge.log(TAG + "ENROLL ok sysType=" + sysType + " pwdType=" + pwdType
                            + " hasAnswer=" + (answerHash != null) + " hasEmail=" + (!email.isEmpty()));

                    Map<Integer, byte[]> resp = new HashMap<>();
                    resp.put(PMS_HANDLER_T, handler);
                    return buildResponse(methodType, 0, resp);
                }

                case CE_CMD_PMS_GET_INFO: {
                    JSONObject entry = root.optJSONObject(key);
                    Map<Integer, byte[]> resp = new HashMap<>();
                    if (entry == null || entry.optInt("pwdType", 0) <= 0) {
                        resp.put(PMS_PWD_TYPE_T, intToBE(0));
                        resp.put(PMS_PWD_RETRY_COUNT_LEFT_T, intToBE(5));
                        resp.put(PMS_PWD_LOCK_TIME_LEFT_T, intToBE(0));
                        resp.put(PMS_SECURE_QUESTION_RETRY_COUNT_LEFT_T, intToBE(5));
                        resp.put(PMS_SECURE_QUESTION_LOCK_TIME_LEFT_T, intToBE(0));
                        return buildResponse(methodType, 0, resp);
                    }
                    resp.put(PMS_PWD_TYPE_T, intToBE(entry.optInt("pwdType", 0)));
                    String handlerB64 = entry.optString("handler", "");
                    if (!handlerB64.isEmpty()) {
                        resp.put(PMS_HANDLER_T, Base64.decode(handlerB64, Base64.NO_WRAP));
                    }
                    resp.put(PMS_PWD_RETRY_COUNT_LEFT_T, intToBE(5));
                    resp.put(PMS_PWD_LOCK_TIME_LEFT_T, intToBE(0));
                    resp.put(PMS_SECURE_QUESTION_RETRY_COUNT_LEFT_T, intToBE(5));
                    resp.put(PMS_SECURE_QUESTION_LOCK_TIME_LEFT_T, intToBE(0));
                    String email = entry.optString("email", "");
                    if (!email.isEmpty()) {
                        resp.put(PMS_HIDE_EMAIL_T, email.getBytes(StandardCharsets.UTF_8));
                    }
                    return buildResponse(methodType, 0, resp);
                }

                case CE_CMD_PMS_VERIFY: {
                    JSONObject entry = root.optJSONObject(key);
                    if (entry == null || entry.optInt("pwdType", 0) <= 0) {
                        return buildResponse(methodType, 1, null);
                    }
                    int verifyType = getIntParam(params, PMS_VERIFY_TYPE_T, 0);
                    byte[] verifyBuf = params.get(PMS_VERIFY_BUFFER_T);
                    boolean matched = false;

                    if (verifyType == VERIFY_USE_PWD && verifyBuf != null) {
                        byte[] storedHash = Base64.decode(entry.optString("pwdHash", ""), Base64.NO_WRAP);
                        byte[] storedHandler = Base64.decode(entry.optString("handler", ""), Base64.NO_WRAP);
                        // PrivacyPasswordController builds a 40-byte array: [32B sha256(pwd)][8B handler]
                        byte[] combined = new byte[40];
                        System.arraycopy(storedHash, 0, combined, 0, Math.min(storedHash.length, 32));
                        System.arraycopy(storedHandler, 0, combined, 32, Math.min(storedHandler.length, 8));
                        byte[] expected = sha256(combined);
                        matched = MessageDigest.isEqual(verifyBuf, expected);
                    } else if (verifyType == VERIFY_USE_SECURE_QUESTION && verifyBuf != null) {
                        String ansB64 = entry.optString("answerHash", "");
                        if (!ansB64.isEmpty()) {
                            byte[] storedAns = Base64.decode(ansB64, Base64.NO_WRAP);
                            matched = MessageDigest.isEqual(verifyBuf, storedAns);
                        }
                    } else if (verifyBuf != null && verifyBuf.length > 0) {
                        // Biometric / token / account reset verification
                        matched = true;
                    }

                    if (!matched) {
                        XposedBridge.log(TAG + "VERIFY failed sysType=" + sysType + " verifyType=" + verifyType);
                        return buildResponse(methodType, 1, null);
                    }

                    byte[] challenge = new byte[64];
                    RNG.nextBytes(challenge);
                    entry.put("lastChallenge", Base64.encodeToString(challenge, Base64.NO_WRAP));
                    root.put(key, entry);
                    saveRoot(root);

                    Map<Integer, byte[]> resp = new HashMap<>();
                    resp.put(PMS_CHALLENGE_T, challenge);
                    return buildResponse(methodType, 0, resp);
                }

                case CE_CMD_PMS_MODIFY: {
                    JSONObject entry = root.optJSONObject(key);
                    if (entry == null) {
                        return buildResponse(methodType, 1, null);
                    }
                    int infoType = getIntParam(params, PMS_INFO_TYPE_T, 0);
                    byte[] infoBuf = params.get(PMS_INFO_BUFFER_T);
                    if (infoBuf == null || infoBuf.length == 0) {
                        return buildResponse(methodType, 1, null);
                    }
                    Map<Integer, byte[]> resp = new HashMap<>();
                    if (infoType == VERIFY_USE_PWD) {
                        int newPwdType = getIntParam(params, PMS_PWD_TYPE_T, entry.optInt("pwdType", 2));
                        byte[] newHandler = new byte[8];
                        RNG.nextBytes(newHandler);
                        newHandler[0] |= 0x01;
                        entry.put("pwdType", newPwdType);
                        entry.put("pwdHash", Base64.encodeToString(infoBuf, Base64.NO_WRAP));
                        entry.put("handler", Base64.encodeToString(newHandler, Base64.NO_WRAP));
                        resp.put(PMS_HANDLER_T, newHandler);
                    } else if (infoType == VERIFY_USE_SECURE_QUESTION) {
                        entry.put("answerHash", Base64.encodeToString(infoBuf, Base64.NO_WRAP));
                    } else if (infoType == VERIFY_USE_EMAIL) {
                        entry.put("email", new String(infoBuf, StandardCharsets.UTF_8));
                    }
                    root.put(key, entry);
                    saveRoot(root);
                    XposedBridge.log(TAG + "MODIFY ok sysType=" + sysType + " infoType=" + infoType);
                    return buildResponse(methodType, 0, resp);
                }

                case CE_CMD_PMS_DELETE: {
                    root.remove(key);
                    saveRoot(root);
                    XposedBridge.log(TAG + "DELETE ok sysType=" + sysType);
                    return buildResponse(methodType, 0, null);
                }

                case CE_CMD_PMS_RESET_ALL_DATA: {
                    saveRoot(new JSONObject());
                    XposedBridge.log(TAG + "RESET_ALL ok");
                    return buildResponse(methodType, 0, null);
                }

                case CE_CMD_PMS_REQUEST_ENCRYPT_DATA: {
                    byte[] src = params.get(PMS_COMMON_BUFFER0_T);
                    if (src == null || src.length == 0) {
                        src = new byte[32];
                        RNG.nextBytes(src);
                    }
                    Map<Integer, byte[]> resp = new HashMap<>();
                    resp.put(PMS_ENC_BUFFER_T, src);
                    return buildResponse(methodType, 0, resp);
                }

                default:
                    return null;
            }
        }
    }

    private static ContentResolver getResolver() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Application app = (Application) at.getMethod("currentApplication").invoke(null);
            if (app != null) {
                return app.getContentResolver();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static JSONObject loadRoot() {
        try {
            ContentResolver cr = getResolver();
            if (cr != null) {
                String raw = Settings.Secure.getString(cr, SECURE_KEY);
                if (raw != null && !raw.isEmpty()) {
                    return new JSONObject(raw);
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "loadRoot error: " + t);
        }
        return new JSONObject();
    }

    private static void saveRoot(JSONObject obj) {
        try {
            ContentResolver cr = getResolver();
            if (cr != null) {
                Settings.Secure.putString(cr, SECURE_KEY, obj.toString());
            } else {
                XposedBridge.log(TAG + "saveRoot: ContentResolver is null!");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "saveRoot error: " + t);
        }
    }

    private static Map<Integer, byte[]> parseRequestParams(byte[] cmd) throws Exception {
        Map<Integer, byte[]> map = new HashMap<>();
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(cmd));
        dis.readInt(); // methodType
        dis.readInt(); // bufferSize (10000)
        int paramNum = dis.readInt();
        for (int i = 0; i < paramNum && dis.available() >= 8; i++) {
            int pType = dis.readInt();
            int pLen = dis.readInt();
            if (pLen < 0 || pLen > dis.available()) break;
            byte[] data = new byte[pLen];
            dis.readFully(data);
            map.put(pType, data);
        }
        return map;
    }

    private static int getIntParam(Map<Integer, byte[]> params, int key, int defVal) {
        byte[] b = params.get(key);
        if (b == null || b.length < 4) return defVal;
        return readIntBE(b, 0);
    }

    private static byte[] buildResponse(int methodType, int exeResultCode, Map<Integer, byte[]> params) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeInt(methodType);
        dos.writeInt(exeResultCode);
        int count = (params == null) ? 0 : params.size();
        dos.writeInt(count);
        if (params != null) {
            for (Map.Entry<Integer, byte[]> e : params.entrySet()) {
                byte[] val = e.getValue();
                if (val == null || val.length == 0) continue;
                dos.writeInt(e.getKey());
                dos.writeInt(val.length);
                dos.write(val);
            }
        }
        dos.flush();
        return baos.toByteArray();
    }

    private static int readIntBE(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
                | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8)
                | (b[off + 3] & 0xFF);
    }

    private static byte[] intToBE(int v) {
        return new byte[]{
                (byte) ((v >>> 24) & 0xFF),
                (byte) ((v >>> 16) & 0xFF),
                (byte) ((v >>> 8) & 0xFF),
                (byte) (v & 0xFF)
        };
    }

    private static byte[] sha256(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return md.digest(data);
    }
}
