package cn.cqupt.apptong.vpn;

import android.content.Context;
import io.dcloud.application.DCloudApplication;

public class CampusVpnApplication extends DCloudApplication {
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        CampusVpnSession.INSTANCE.initialize(base);
    }
}
