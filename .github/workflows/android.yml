package io.github.yylsping.wechatantirecall;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

/**
 * Modern libxposed API 102 entry point for supported WeChat versions.
 *
 * <p>Keeps the original message on peer recall and inserts a native-style system
 * notice row without touching module metadata columns or background polling.
 */
public final class WeChatAntiRecall extends XposedModule {

    static final String TARGET_PACKAGE = "com.tencent.mm";

    // 控制日常运行日志输出，减少 logcat 特征暴露；排查问题时可临时设为 true
    private static final boolean VERBOSE_LOG = false;
    private static final String TAG = "MMRevokeGuard";

    private static final String DEFAULT_NOTICE = "\u5bf9\u65b9\u5c1d\u8bd5\u64a4\u56de\u4e00\u6761\u6d88\u606f";
    private static final String ATTEMPT_SUFFIX = "\u5c1d\u8bd5\u64a4\u56de\u4e00\u6761\u6d88\u606f";
    private static final int CACHE_LIMIT = 512;
    private static final int TYPE_SYSTEM = 10000;
    private static final int STATUS_SYSTEM_DEFAULT = 6;
    private static final long MARKER_DELAY_MS = 650L;

    private final AtomicBoolean attachHookInstalled = new AtomicBoolean(false);
    private final AtomicBoolean businessHooksInstalled = new AtomicBoolean(false);
    private final BoundedSet<String> insertedMarkers = new BoundedSet<>(CACHE_LIMIT);
    private final ScheduledExecutorService finalizer = createFinalizer();

    private volatile boolean mainProcess;
    private volatile ReflectionCache reflection;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        mainProcess = TARGET_PACKAGE.equals(param.getProcessName());
        if (!mainProcess) {
            detach();
            return;
        }
        debug("loaded in main process; api=" + getApiVersion());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!mainProcess
                || !TARGET_PACKAGE.equals(param.getPackageName())
                || !param.isFirstPackage()) {
            return;
        }
        if (!attachHookInstalled.compareAndSet(false, true)) {
            return;
        }

        try {
            Method attach = Application.class.getDeclaredMethod("attach", Context.class);
            attach.setAccessible(true);
            hook(attach)
                    .setPriority(XposedInterface.PRIORITY_HIGHEST)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        Object arg0 = chain.getArg(0);
                        if (arg0 instanceof Context) {
                            installBusinessHooks((Context) arg0, param.getClassLoader());
                        }
                        return result;
                    });
        } catch (Throwable error) {
            failure("attach hook failed", error);
        }
    }

    private void installBusinessHooks(Context context, ClassLoader loader) {
        if (!businessHooksInstalled.compareAndSet(false, true)) {
            return;
        }
        try {
            Context appContext = context.getApplicationContext();
            if (appContext == null || loader == null) {
                return;
            }
            PackageInfo info = appContext.getPackageManager().getPackageInfo(TARGET_PACKAGE, 0);
            long versionCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode()
                    : info.versionCode;

            SupportedVersions.VersionSpec spec =
                    SupportedVersions.find(info.versionName, versionCode);
            if (spec == null) {
                debug("unsupported version: " + info.versionName + " (" + versionCode + ")");
                return;
            }

            ReflectionCache cache = ReflectionCache.resolve(loader, spec);
            reflection = cache;
            hookRevokeHandler(cache);
            debug("business hook ready for " + info.versionName);
        } catch (Throwable error) {
            failure("install business hooks failed", error);
        }
    }

    private void hookRevokeHandler(ReflectionCache cache) {
        hook(cache.revokeMethod)
                .setPriority(10_000)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    RecallContext recall;
                    try {
                        Object arg0 = chain.getArg(0);
                        Object arg1 = chain.getArg(1);
                        if (!(arg0 instanceof String) || !(arg1 instanceof Number)) {
                            return chain.proceed();
                        }

                        String talker = (String) arg0;
                        long serverId = ((Number) arg1).longValue();
                        if (TextUtils.isEmpty(talker) || serverId == 0L) {
                            return chain.proceed();
                        }

                        Object storage = cache.getMessageStorage();
                        if (storage == null) {
                            return chain.proceed();
                        }

                        Object original = invoke(cache.storageFindMessage, storage, talker, serverId);
                        if (original == null) {
                            return chain.proceed();
                        }

                        long localId = number(invoke(cache.messageGetId, original), 0L).longValue();
                        if (localId == 0L) {
                            return chain.proceed();
                        }

                        int type = number(invoke(cache.messageGetType, original), 0).intValue();
                        boolean nativeProcessed = Boolean.TRUE.equals(
                                invoke(cache.messageIsNativeRevokeProcessed, original));
                        if (nativeProcessed || isNativeRecallType(type)) {
                            return chain.proceed();
                        }

                        int isSend = number(invoke(cache.messageIsSend, original), 0).intValue();
                        if (isSend != 0) {
                            return chain.proceed();
                        }

                        long createTime = number(
                                invoke(cache.messageGetCreateTime, original),
                                System.currentTimeMillis()).longValue();

                        List<Object> args = chain.getArgs();
                        String replacement = (args != null && args.size() > 3
                                && args.get(3) instanceof String)
                                ? (String) args.get(3)
                                : null;

                        recall = new RecallContext(
                                talker,
                                serverId,
                                localId,
                                createTime,
                                buildRecallNotice(replacement)
                        );
                    } catch (Throwable error) {
                        failure("inspect revoke failed; fallback to native", error);
                        return chain.proceed();
                    }

                    // 仅跳过本地销毁/覆盖原消息，在独立延迟任务中补写系统提示行
                    scheduleNotice(recall);
                    return null;
                });
    }

    private void scheduleNotice(RecallContext recall) {
        String key = markerKey(recall);
        if (insertedMarkers.contains(key)) {
            return;
        }
        try {
            finalizer.schedule(() -> finalizeRecall(recall), MARKER_DELAY_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable error) {
            failure("schedule notice failed", error);
        }
    }

    private static boolean isNativeRecallType(int type) {
        return type == 268445456 || type == 268445458 || type == 285222674;
    }

    private void finalizeRecall(RecallContext recall) {
        try {
            insertNoticeOnce(recall);
        } catch (Throwable error) {
            insertedMarkers.remove(markerKey(recall));
            failure("insert notice failed", error);
        }
    }

    private void insertNoticeOnce(RecallContext recall) throws Throwable {
        String key = markerKey(recall);
        if (!insertedMarkers.add(key)) {
            return;
        }
        ReflectionCache cache = reflection;
        if (cache == null) {
            insertedMarkers.remove(key);
            return;
        }

        Object marker = cache.messageConstructor.newInstance();
        long noticeTime = Math.max(System.currentTimeMillis(), recall.createTime + 1L);

        invoke(cache.messageSetTalker, marker, recall.talker);
        invoke(cache.messageSetContent, marker, recall.noticeText);
        invoke(cache.messageSetType, marker, TYPE_SYSTEM);
        invoke(cache.messageSetCreateTime, marker, noticeTime);
        invoke(cache.messageSetIsSend, marker, 0);
        invoke(cache.messageSetStatus, marker, STATUS_SYSTEM_DEFAULT);

        long insertedId = number(invoke(cache.insertMessage, null, marker), -1L).longValue();
        if (insertedId > 0L) {
            debug("notice inserted for serverId=" + recall.serverId);
        } else {
            insertedMarkers.remove(key);
        }
    }

    private static String markerKey(RecallContext recall) {
        return recall.talker + ':' + recall.serverId;
    }

    private static String buildRecallNotice(String nativeReplacement) {
        if (TextUtils.isEmpty(nativeReplacement)) {
            return DEFAULT_NOTICE;
        }
        String trimmed = nativeReplacement.trim();
        String[] revokePhrases = {
                "\u64a4\u56de\u4e86\u4e00\u6761\u6d88\u606f",
                "\u64a4\u56de"
        };
        for (String phrase : revokePhrases) {
            int idx = trimmed.indexOf(phrase);
            if (idx >= 0) {
                String actor = trimmed.substring(0, idx).trim();
                return TextUtils.isEmpty(actor) ? DEFAULT_NOTICE : actor + ATTEMPT_SUFFIX;
            }
        }
        return DEFAULT_NOTICE;
    }

    private static ScheduledExecutorService createFinalizer() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "mm-revoke-worker");
            thread.setDaemon(true);
            return thread;
        });
    }

    private void debug(String message) {
        if (VERBOSE_LOG) {
            log(Log.DEBUG, TAG, message);
        }
    }

    private void failure(String message, Throwable error) {
        if (VERBOSE_LOG) {
            log(Log.ERROR, TAG, message, error);
        } else {
            log(Log.ERROR, TAG, message + ": " + error.getClass().getSimpleName());
        }
    }

    private static Number number(Object value, Number fallback) {
        return (value instanceof Number) ? (Number) value : fallback;
    }

    private static Object invoke(Method method, Object receiver, Object... args) throws Throwable {
        try {
            return method.invoke(receiver, args);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            throw cause != null ? cause : error;
        }
    }

    private static final class ReflectionCache {
        final Constructor<?> messageConstructor;
        final Method coreGetInstance;
        final Method coreGetStorage;
        final Method storageFindMessage;
        final Method messageGetId;
        final Method messageGetType;
        final Method messageGetCreateTime;
        final Method messageIsNativeRevokeProcessed;
        final Method messageIsSend;
        final Method messageSetTalker;
        final Method messageSetContent;
        final Method messageSetType;
        final Method messageSetCreateTime;
        final Method messageSetIsSend;
        final Method messageSetStatus;
        final Method insertMessage;
        final Method revokeMethod;

        private ReflectionCache(ClassLoader loader, SupportedVersions.VersionSpec spec)
                throws Exception {
            Class<?> messageClass = load(loader, spec.messageClass);
            Class<?> messageStorageClass = load(loader, spec.messageStorageClass);
            Class<?> coreClass = load(loader, spec.coreClass);
            Class<?> messageLogicClass = load(loader, spec.messageLogicClass);
            Class<?> consumerClass = load(loader, spec.consumerClass);
            Class<?> envelopeClass = load(loader, spec.envelopeClass);

            messageConstructor = constructor(messageClass);
            coreGetInstance = method(coreClass, spec.coreGetInstance);
            coreGetStorage = method(coreGetInstance.getReturnType(), spec.coreGetStorage);
            storageFindMessage = method(messageStorageClass, spec.storageFindMessage,
                    String.class, long.class);
            messageGetId = method(messageClass, "getMsgId");
            messageGetType = method(messageClass, "getType");
            messageGetCreateTime = method(messageClass, "getCreateTime");
            messageIsNativeRevokeProcessed = method(messageClass,
                    spec.messageIsNativeRevokeProcessed);
            messageIsSend = method(messageClass, spec.messageIsSend);
            messageSetTalker = method(messageClass, spec.messageSetTalker, String.class);
            messageSetContent = method(messageClass, spec.messageSetContent, String.class);
            messageSetType = method(messageClass, "setType", int.class);
            messageSetCreateTime = method(messageClass, spec.messageSetCreateTime, long.class);
            messageSetIsSend = method(messageClass, spec.messageSetIsSend, int.class);
            messageSetStatus = method(messageClass, spec.messageSetStatus, int.class);
            insertMessage = method(messageLogicClass, spec.insertMessage, messageClass);
            revokeMethod = findRevokeMethod(consumerClass, spec.revokeMethod, envelopeClass);
        }

        static ReflectionCache resolve(ClassLoader loader, SupportedVersions.VersionSpec spec)
                throws Exception {
            return new ReflectionCache(loader, spec);
        }

        Object getMessageStorage() throws Throwable {
            Object core = invoke(coreGetInstance, null);
            return core != null ? invoke(coreGetStorage, core) : null;
        }

        private static Class<?> load(ClassLoader loader, String name)
                throws ClassNotFoundException {
            return Class.forName(name, false, loader);
        }

        private static Constructor<?> constructor(Class<?> type) throws Exception {
            Constructor<?> value = type.getDeclaredConstructor();
            value.setAccessible(true);
            return value;
        }

        private static Method method(Class<?> type, String name, Class<?>... params)
                throws NoSuchMethodException {
            for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                try {
                    Method value = current.getDeclaredMethod(name, params);
                    value.setAccessible(true);
                    return value;
                } catch (NoSuchMethodException ignored) {
                }
            }
            throw new NoSuchMethodException(type.getName() + '#' + name);
        }

        private static Method findRevokeMethod(
                Class<?> type, String methodName, Class<?> envelopeClass)
                throws NoSuchMethodException {
            try {
                return method(type, methodName, String.class, long.class, envelopeClass,
                        String.class, String.class, String.class);
            } catch (NoSuchMethodException ignored) {
                for (Method candidate : type.getDeclaredMethods()) {
                    Class<?>[] p = candidate.getParameterTypes();
                    if (Modifier.isPublic(candidate.getModifiers())
                            && candidate.getReturnType() == void.class
                            && p.length == 6
                            && p[0] == String.class
                            && p[1] == long.class
                            && p[2] == envelopeClass
                            && p[3] == String.class
                            && p[4] == String.class
                            && p[5] == String.class) {
                        candidate.setAccessible(true);
                        return candidate;
                    }
                }
                throw new NoSuchMethodException(type.getName() + " revoke handler");
            }
        }
    }

    private static final class RecallContext {
        final String talker;
        final long serverId;
        final long localId;
        final long createTime;
        final String noticeText;

        RecallContext(String talker, long serverId, long localId,
                      long createTime, String noticeText) {
            this.talker = talker;
            this.serverId = serverId;
            this.localId = localId;
            this.createTime = createTime;
            this.noticeText = noticeText;
        }
    }

    private static final class BoundedSet<K> {
        private final int limit;
        private final LinkedHashMap<K, Boolean> values = new LinkedHashMap<>();

        BoundedSet(int limit) {
            this.limit = limit;
        }

        synchronized boolean contains(K key) {
            return values.containsKey(key);
        }

        synchronized boolean add(K key) {
            if (values.containsKey(key)) {
                return false;
            }
            values.put(key, Boolean.TRUE);
            while (values.size() > limit) {
                K eldest = values.keySet().iterator().next();
                values.remove(eldest);
            }
            return true;
        }

        synchronized void remove(K key) {
            values.remove(key);
        }
    }
}
