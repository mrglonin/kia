package kia.app.update;
import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;

public class MviteServiceReleaseTest {
    private JSONObject entry() throws Exception {
        return new JSONObject().put("schema",1).put("status","published").put("package","com.sorento.navi")
                .put("certificate_sha256","6c13e4b9cd1a857092d876a14b30d614a62e0e73ed51cc3d75afe8f3014233e5")
                .put("marker","kia.app.integration.MVITE_SERVICE_VERSION").put("marker_min",2).put("version_name","1.4.0")
                .put("version_code",7).put("sha256","ab".repeat(32)).put("size",24123)
                .put("download_url","https://github.com/mrglonin/kia/releases/download/mvite-publisher-v7/kia-mvite-service-7.apk");
    }
    @Test public void readsPublishedOrPendingAndFutureReleases() throws Exception {
        assertEquals(7, MviteServiceRelease.parse(entry()).getVersionCode());
        assertNull(MviteServiceRelease.parse(entry().put("status","awaiting_publisher")));
        assertNotNull(MviteServiceRelease.parse(entry().put("download_url","https://raw.githubusercontent.com/mrglonin/kia/main/updates/mvite/kia-mvite-service-7.apk")));
        assertEquals(8,MviteServiceRelease.parse(entry().put("version_code",8).put("version_name","1.4.1")
            .put("download_url","https://github.com/mrglonin/kia/releases/download/mvite-publisher-v8/kia-mvite-service-8.apk")).getVersionCode());
    }
    @Test public void rejectsUntrustedOldAndMalformedCatalog() throws Exception {
        for (JSONObject bad : new JSONObject[]{entry().put("schema",2), entry().put("status","draft"),entry().put("package","kia.app.mvite.service"),
                entry().put("certificate_sha256","ff".repeat(32)),entry().put("marker","bogus"),entry().put("marker_min",1),
                entry().put("version_code",3),entry().put("version_code",8),entry().put("size",0),entry().put("sha256","G".repeat(64)),
                entry().put("download_url","https://example.org/service.apk")}) {
            assertThrows(IllegalArgumentException.class, () -> MviteServiceRelease.parse(bad));
        }
    }
    @Test public void distinguishesOriginalAndOnlyAllowsRecognizedPublisherService() {
        assertEquals(PublisherInstall.ABSENT,PublisherServiceIdentity.kind(false,false,0,0));
        assertEquals(PublisherInstall.ORIGINAL,PublisherServiceIdentity.kind(true,true,0,1));
        assertEquals(PublisherInstall.ORIGINAL,PublisherServiceIdentity.kind(true,true,0,100));
        assertEquals(PublisherInstall.OTHER,PublisherServiceIdentity.kind(true,false,2,7));
        assertEquals(PublisherInstall.OTHER,PublisherServiceIdentity.kind(true,true,2,0));
        assertEquals(PublisherInstall.OTHER,PublisherServiceIdentity.kind(true,true,1,7));
        assertEquals(PublisherInstall.SERVICE,PublisherServiceIdentity.kind(true,true,2,7));
    }
}
