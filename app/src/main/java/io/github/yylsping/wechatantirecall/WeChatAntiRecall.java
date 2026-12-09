package io.github.yylsping.wechatantirecall;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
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
 * <p>Slim variant: keeps the original message, then inserts a plain native system
 * row saying the peer tried to recall. No clickable locator, no span patching, no
 * writes into the module-owned metadata fields of WeChat's message table.
 */
public final class WeChatAntiRecall extends XposedModule {

    static final String TARGET_PACKAGE = "com.tencent.mm";

    private static final String TAG = "WeChatAntiRecall";
    private static final String DEFAULT_NOTICE = "\u5bf9\u65b9\u5c1d\u8bd5\u64a4\u56de\u4e00\u6761\u6d88\u606f";
    private static final int CACHE_LIMIT = 256;
    private static final int TYPE_SYSTEM = 10000;
    private static final long MARKER_DELAY_MS = 750L;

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
        info("module loaded in main process; framework=" + getFrameworkName()
                + ' ' + getFrameworkVersion() + " api=" + getApiVersion());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!mainProcess || !TARGET_PACKAGE.equals(param.getPackageName())
                || !param.isFirstPackage()) {
            return;
        }
        if (!attachHookInstalled.compareAndSet(false, true)) return;

        try {
            Method attach = Application.class.getDeclaredMethod("attach", Context.class);
            attach.setAccessible(true);
            hook(attach)
                    .setPriority(XposedInterface.PRIORITY_HIGHEST)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("wechat-antirecall.application-attach")
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        installBusinessHooks((Context) chain.getArg(0), param.getClassLoader());
                        return result;
                    });
            info("deterministic attach boundary armed; no delayed protection window");
        } catch (Throwable error) {
            failure("failed to hook Application.attach", error);
        }
    }

    private void installBusinessHooks(Context context, ClassLoader loader) {
        if (!businessHooksInstalled.compareAndSet(false, true)) return;
        try {
            Context appContext = context.getApplicationContext();
            PackageInfo info = appContext.getPackageManager()
                    .getPackageInfo(TARGET_PACKAGE, 0);
            long versionCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
            info("loading for WeChat " + info.versionName + " (" + versionCode + ")");
            SupportedVersions.VersionSpec spec =
                    SupportedVersions.find(info.versionName, versionCode);
            if (spec == null) {
                info("unsupported version; business hooks are not installed");
                return;
            }

            ReflectionCache cache = ReflectionCache.resolve(loader, spec);
            reflection = cache;
            hookRevokeHandler(cache);
            info("hook installed at Application.attach for WeChat "
                    + SupportedVersions.summary() + ": recall path");
        } catch (Throwable error) {
            failure("business hook installation failed", error);
        }
    }

    /**
     * Intercepts WeChat's recall consumer, keeps the local copy of the message and
     * inserts a native system row instead of letting WeChat overwrite it.
     */
    private void hookRevokeHandler(ReflectionCache cache) {
        hook(cache.revokeMethod)
                .setPriority(10_000)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("wechat-antirecall.revoke")
                .intercept(chain -> {
                    RecallContext recall;
                    try {
                        String talker = (String) chain.getArg(0);
                        long serverId = ((Number) chain.getArg(1)).longValue();
                        Object storage = cache.getMessageStorage();
                        Object original = invoke(cache.storageFindMessage, storage,
                                talker, serverId);
                        long localId = number(invoke(cache.messageGetId, original)).longValue();
                        if (localId == 0) {
                            info("revoke target not found serverId=" + serverId);
                            return chain.proceed();
                        }

                        int type = number(invoke(cache.messageGetType, original)).intValue();
                        boolean nativeRevokeProcessed = Boolean.TRUE.equals(
                                invoke(cache.messageIsNativeRevokeProcessed, original));
                        if (nativeRevokeProcessed || isNativeRecallType(type)) {
                            info("native/self revoke already processed localId=" + localId
                                    + " type=" + type + "; native handling preserved");
                            return chain.proceed();
                        }

                        int isSend = number(invoke(cache.messageIsSend, original)).intValue();
                        if (isSend != 0) {
                            info("self revoke identified localId=" + localId
                                    + "; native handling preserved");
                            return chain.proceed();
                        }

                        long createTime = number(invoke(
                                cache.messageGetCreateTime, original)).longValue();
                        recall = new RecallContext(talker, serverId, localId, createTime,
                                buildRecallNotice((String) chain.getArg(3)));
                    } catch (Throwable error) {
                        failure("revoke inspection failed; native handling preserved", error);
                        return chain.proceed();
                    }

                    // The protocol event is already parsed; skip only the destructive
                    // local overwrite, then insert the notice outside the sync locks.
                    info("revoke identified localId=" + recall.localId
                            + " serverId=" + recall.serverId
                            + "; local overwrite skipped");
                    try {
                        finalizer.schedule(() -> finalizeRecall(recall),
                                MARKER_DELAY_MS, TimeUnit.MILLISECONDS);
                    } catch (Throwable error) {
                        failure("recall notice scheduling failed", error);
                    }
                    return null;
                });
    }

    private static boolean isNativeRecallType(int type) {
        return type == 268445456 || type == 268445458 || type == 285222674;
    }

    private void finalizeRecall(RecallContext recall) {
        try {
            insertNoticeOnce(recall);
        } catch (Throwable error) {
            insertedMarkers.remove(markerKey(recall));
            failure("recall notice insertion failed", error);
        }
    }

    private void insertNoticeOnce(RecallContext recall) throws Throwable {
        String key = markerKey(recall);
        if (!insertedMarkers.add(key)) return;
        ReflectionCache cache = reflection;
        if (cache == null) {
            insertedMarkers.remove(key);
            return;
        }

        Object marker = cache.messageConstructor.newInstance();
        invoke(cache.messageSetTalker, marker, recall.talker);
        invoke(cache.messageSetContent, marker, recall.noticeText);
        invoke(cache.messageSetType, marker, TYPE_SYSTEM);
        invoke(cache.messageSetCreateTime, marker,
                Math.max(System.currentTimeMillis(), recall.createTime + 1));
        invoke(cache.messageSetIsSend, marker, 0);
        invoke(cache.messageSetStatus, marker, 6);

        long insertedId = number(invoke(cache.insertMessage, null, marker)).longValue();
        if (insertedId > 0) {
            info("recall notice inserted localId=" + insertedId
                    + " for serverId=" + recall.serverId);
        } else {
            insertedMarkers.remove(key);
            info("recall notice insert failed for serverId=" + recall.serverId);
        }
    }

    private static String markerKey(RecallContext recall) {
        return Integer.toHexString(recall.talker.hashCode()) + ':' + recall.serverId;
    }

    /**
     * Reuses WeChat's own wording ("张三撤回了一条消息" -> "张三尝试撤回一条消息") so
     * the notice reads like a native system row.
     */
    private static String buildRecallNotice(String nativeReplacement) {
        if (nativeReplacement == null || nativeReplacement.isEmpty()) {
            return DEFAULT_NOTICE;
        }
        String[] revokePhrases = {
                "\u64a4\u56de\u4e86\u4e00\u6761\u6d88\u606f",
                "\u64a4\u56de\u4e00\u6761\u6d88\u606f",
                "\u64a4\u56de"
        };
        for (String phrase : revokePhrases) {
            int index = nativeReplacement.indexOf(phrase);
            if (index >= 0) {
                return nativeReplacement.substring(0, index)
                        + "\u5c1d\u8bd5\u64a4\u56de\u4e00\u6761\u6d88\u606f";
            }
        }
        return DEFAULT_NOTICE;
    }

    private static ScheduledExecutorService createFinalizer() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "wechat-anti-recall-finalizer");
            thread.setDaemon(true);
            return thread;
        });
    }

    private void info(String message) {
        log(Log.INFO, TAG, message);
    }

    private void failure(String message, Throwable error) {
        log(Log.ERROR, TAG, message, error);
    }

    private static Number number(Object value) {
        return (Number) value;
    }

    private static Object invoke(Method method, Object receiver, Object... args)
            throws Throwable {
        try {
            return method.invoke(receiver, args);
        } catch (InvocationTargetException error) {
            throw error.getCause();
        }
    }

    /** Lazily resolved WeChat internals for the matched build. */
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
            messageGetCreateTime = method(messageClass, spec.messageGetCreateTime);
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
            return invoke(coreGetStorage, core);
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

        synchronized boolean add(K key) {
            if (values.containsKey(key)) return false;
            values.put(key, Boolean.TRUE);
            trim(values, limit);
            return true;
        }

        synchronized void remove(K key) {
            values.remove(key);
        }
    }

    private static <K, V> void trim(LinkedHashMap<K, V> values, int limit) {
        while (values.size() > limit) {
            K eldest = values.keySet().iterator().next();
            values.remove(eldest);
        }
    }
}
