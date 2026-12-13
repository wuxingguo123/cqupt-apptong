package cn.cqupt.apptong.sparevpn;

import java.net.InetAddress;
import java.nio.ByteBuffer;

final class SportsRoute {
    // Same destination as sportsOrigin in src/features/zhihuitiyu/portal.ts.
    private static final int SPORTS = (172 << 24) | (20 << 16) | (2 << 8) | 228;

    static boolean matches(InetAddress network, int prefix) {
        byte[] address = network.getAddress();
        if (address.length != 4 || prefix < 1 || prefix > 32) return false;
        return (ByteBuffer.wrap(address).getInt() ^ SPORTS) >>> (32 - prefix) == 0;
    }
}
