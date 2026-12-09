package kia.app.update.mvite;

import static org.junit.Assert.*;
import java.net.URL;
import org.json.JSONObject;
import org.junit.Test;

public class MviteNavigatorCatalogTest {
    private final MviteNavigatorCatalog catalog = MviteNavigatorCatalog.INSTANCE;
    private static final String REFERENCE = "YNavi_28_5_1_MVite_1_4-i_arm64-v8a.apk";
    private JSONObject entry(String name) throws Exception {
        return new JSONObject().put("type", "file").put("name", name)
            .put("path", "/Навигация/" + name).put("size", 229386649)
            .put("sha256", MviteNavigatorCatalog.REFERENCE_SHA);
    }

    @Test public void identifiesReferenceByContentAndReadsAbi() throws Exception {
        MviteNavigatorCatalog.Entry e = catalog.entry(entry(REFERENCE));
        assertTrue(e.getReference());
        assertEquals("arm64-v8a", e.getAbi());
        MviteNavigatorCatalog.Entry other = catalog.entry(entry("YNavi_29_MVite_3_x86_64.apk").put("sha256","ab".repeat(32)));
        assertFalse(other.getReference());
        assertEquals("x86_64", other.getAbi());
        assertFalse(catalog.entry(entry(REFERENCE).put("sha256","12".repeat(32))).getReference());
    }

    @Test public void multiArchitectureNamesDeferToActualArchiveLibraries() throws Exception {
        assertNull(catalog.entry(entry("YNavi_28_5_1_MVite_1_4_ARM_X86.apk")).getAbi());
        assertNull(catalog.entry(entry("YNavi_28_MVite_arm64-v8a_x86_64.apk")).getAbi());
        assertEquals("x86", catalog.entry(entry("YNavi_28_MVite_x86.apk")).getAbi());
    }

    @Test public void omitsUnrelatedUnsafeAndIncompleteEntries() throws Exception {
        for (String name : new String[]{"Навигатор_14.8.4_arm64_SMOD_2.apk", "YNavi_MViteFake.apk",
            "YNavi_MVite/../file.apk", "YNavi_MVite_arm64.txt", "YNavi_MVite\n.apk"}) assertNull(catalog.entry(entry(name)));
        for (JSONObject item : new JSONObject[]{entry(REFERENCE).put("path","/Другое/"+REFERENCE),
            entry(REFERENCE).put("type","dir"), entry(REFERENCE).put("sha256","null"),
            entry(REFERENCE).put("size",0), entry(REFERENCE).put("size",1L<<32)}) assertNull(catalog.entry(item));
    }

    @Test public void scopesDownloadAndExposesOnlyCompletedNames() throws Exception {
        for (String url : new String[]{"https://cloud-api.yandex.net/a", "https://downloader.disk.yandex.ru/b",
            "https://mds.storage.yandex.net/c"}) assertTrue(catalog.allowedUrl(new URL(url)));
        for (String url : new String[]{"http://mds.storage.yandex.net/c", "https://disk.yandex.ru.evil.example/",
            "https://evilyandex.net/c", "https://user@disk.yandex.ru/x","https://disk.yandex.ru:8443/x"}) assertFalse(catalog.allowedUrl(new URL(url)));
        assertTrue(catalog.isVerifiedName(catalog.verifiedName(MviteNavigatorCatalog.REFERENCE_SHA)));
        assertFalse(catalog.isVerifiedName("download-1.partial.apk"));
        assertFalse(catalog.isVerifiedName("../"+catalog.verifiedName(MviteNavigatorCatalog.REFERENCE_SHA)));
    }

    @Test public void onlyCloudDownloadsWithMatchingMetadataCanResume() {
        String sha = MviteNavigatorCatalog.REFERENCE_SHA;
        assertTrue(catalog.canResume(true, sha, 42, sha, 42));
        assertFalse(catalog.canResume(false, sha, 42, sha, 42));
        assertFalse(catalog.canResume(true, sha, 43, sha, 42));
        assertFalse(catalog.canResume(true, null, 42, sha, 42));
        assertFalse(catalog.canResume(true, "other", 42, "other", 42));
        assertFalse(catalog.canResume(true, sha, -1, sha, -1));
    }

    @Test public void pinsRealSignerAndRejectsWrongPackageSignatureAndDowngrade() {
        String signer = "167197a6b22734cb462fdc7700127f19298e20eca0ee5147c0a338c2f03be6d1";
        assertNull(catalog.archiveIdentityError("ru.yandex.yandexnavi", signer));
        assertNotNull(catalog.archiveIdentityError("kia.app", signer));
        assertNotNull(catalog.archiveIdentityError("ru.yandex.yandexnavi", "ab".repeat(32)));
        assertNotNull(catalog.archiveIdentityError("ru.yandex.yandexnavi", null));
        assertNull(catalog.compatibilityError(true,7,7));
        assertNull(catalog.compatibilityError(true,7,8));
        assertNotNull(catalog.compatibilityError(false,7,8));
        assertNotNull(catalog.compatibilityError(true,9,8));
    }
}
