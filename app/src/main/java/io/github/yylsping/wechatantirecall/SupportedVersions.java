package io.github.yylsping.wechatantirecall;

/**
 * Symbol table for the single supported WeChat build.
 *
 * <p>Deliberately free of any Xposed API reference: the module APK itself has no
 * libxposed classes on its classpath, so anything the launcher UI touches must not
 * pull in {@link WeChatAntiRecall}.
 */
final class SupportedVersions {

    private SupportedVersions() {
    }

    static final String VERSION_NAME = "8.0.80";
    static final long VERSION_CODE = 3202L;

    static final VersionSpec WECHAT_8_0_80 = new VersionSpec(
            "com.tencent.mm.storage.f9",
            "com.tencent.mm.storage.g9",
            "c61.h9",
            "c61.aa",
            "c61.t",
            "com.tencent.mm.modelbase.p0",
            "b",
            "v",
            "k4",
            "V2",
            "D0",
            "t1",
            "c1",
            "f1",
            "k1",
            "s1",
            "z",
            "c"
    );

    static VersionSpec find(String versionName, long versionCode) {
        if (VERSION_NAME.equals(versionName) && VERSION_CODE == versionCode) {
            return WECHAT_8_0_80;
        }
        return null;
    }

    static String summary() {
        return VERSION_NAME + " (" + VERSION_CODE + ")";
    }

    /** Obfuscated symbols of WeChat 8.0.80 (3202). */
    static final class VersionSpec {
        final String messageClass;
        final String messageStorageClass;
        final String coreClass;
        final String messageLogicClass;
        final String consumerClass;
        final String envelopeClass;
        final String coreGetInstance;
        final String coreGetStorage;
        final String storageFindMessage;
        final String messageIsNativeRevokeProcessed;
        final String messageIsSend;
        final String messageSetTalker;
        final String messageSetContent;
        final String messageSetCreateTime;
        final String messageSetIsSend;
        final String messageSetStatus;
        final String insertMessage;
        final String revokeMethod;

        VersionSpec(
                String messageClass,
                String messageStorageClass,
                String coreClass,
                String messageLogicClass,
                String consumerClass,
                String envelopeClass,
                String coreGetInstance,
                String coreGetStorage,
                String storageFindMessage,
                String messageIsNativeRevokeProcessed,
                String messageIsSend,
                String messageSetTalker,
                String messageSetContent,
                String messageSetCreateTime,
                String messageSetIsSend,
                String messageSetStatus,
                String insertMessage,
                String revokeMethod) {
            this.messageClass = messageClass;
            this.messageStorageClass = messageStorageClass;
            this.coreClass = coreClass;
            this.messageLogicClass = messageLogicClass;
            this.consumerClass = consumerClass;
            this.envelopeClass = envelopeClass;
            this.coreGetInstance = coreGetInstance;
            this.coreGetStorage = coreGetStorage;
            this.storageFindMessage = storageFindMessage;
            this.messageIsNativeRevokeProcessed = messageIsNativeRevokeProcessed;
            this.messageIsSend = messageIsSend;
            this.messageSetTalker = messageSetTalker;
            this.messageSetContent = messageSetContent;
            this.messageSetCreateTime = messageSetCreateTime;
            this.messageSetIsSend = messageSetIsSend;
            this.messageSetStatus = messageSetStatus;
            this.insertMessage = insertMessage;
            this.revokeMethod = revokeMethod;
        }
    }
}
