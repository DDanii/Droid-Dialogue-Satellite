package org.droiddialogue.test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.droiddialogue.core.Dbg;
import org.droiddialogue.dlna.MediaBackend;
import org.droiddialogue.esphome.ApiServer;
import org.droiddialogue.esphome.EsphomeSatellite;
import org.droiddialogue.esphome.Frames;
import org.droiddialogue.esphome.Mdns;
import org.droiddialogue.esphome.Msg;
import org.droiddialogue.esphome.Pb;

/**
 * Tests of the ESPHome API side. A fake Home Assistant talks to the real server over loopback, using
 * the message layouts of ESPHome's api.proto. That proves the app follows those layouts and handles
 * its flows; it cannot prove that a real Home Assistant behaves the way the fake does.
 */
final class EsphomeTests {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    static void check(boolean ok, String msg) {
        TestAll.check(ok, msg);
    }

    interface Cond {
        boolean ok();
    }

    static boolean waitUntil(Cond c, long ms) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (c.ok()) {
                return true;
            }
            Thread.sleep(10);
        }
        return c.ok();
    }

    static void run() throws Exception {
        testPb();
        testFrames();
        testMessages();
        testMdns();
        testIdentity();
        testHandshakeAndEntities();
        testMediaPlayer();
        testLocalWakeFlow();
        testHomeAssistantWakeFlow();
        testAnnounce();
        testConfigAndLogs();
        testRobustness();
    }

    // ------------------------------------------------------------------ fakes

    static final class FakeMedia implements MediaBackend {
        volatile int state = NO_MEDIA;
        volatile String uri = "";
        volatile int volume = 40;
        volatile boolean muted;
        volatile boolean failLoad;
        volatile Listener listener;
        final List<String> loaded = Collections.synchronizedList(new ArrayList<String>());

        public void setListener(Listener l) {
            listener = l;
        }

        private void set(int s) {
            if (state != s) {
                state = s;
                Listener l = listener;
                if (l != null) {
                    l.onStateChanged(s);
                }
            }
        }

        public void setUri(String u) {
            if (failLoad) {
                throw new IllegalStateException("cannot load");
            }
            uri = u;
            loaded.add(u);
            set(u.length() == 0 ? NO_MEDIA : STOPPED);
        }

        public void play() {
            if (uri.length() == 0) {
                throw new IllegalStateException("no media");
            }
            set(PLAYING);
        }

        public void pause() {
            if (state == PLAYING) {
                set(PAUSED);
            }
        }

        public void stop() {
            if (uri.length() > 0) {
                set(STOPPED);
            }
        }

        public void seek(long ms) {
        }

        public int getState() {
            return state;
        }

        public long getPositionMs() {
            return 0;
        }

        public long getDurationMs() {
            return 0;
        }

        public int getVolume() {
            return volume;
        }

        public void setVolume(int v) {
            volume = v;
        }

        public boolean isMuted() {
            return muted;
        }

        public void setMuted(boolean m) {
            muted = m;
        }

        /** The sound played to its end. */
        void finish() {
            set(STOPPED);
        }
    }

    /** Home Assistant, as far as the device can tell. */
    static final class FakeHa {
        final Socket socket;
        final OutputStream out;
        final LinkedBlockingQueue<Frames.Frame> frames = new LinkedBlockingQueue<Frames.Frame>();
        volatile boolean eof;

        FakeHa(int port) throws IOException {
            socket = new Socket("127.0.0.1", port);
            socket.setTcpNoDelay(true);
            out = socket.getOutputStream();
            final InputStream in = socket.getInputStream();
            Thread t = new Thread(new Runnable() {
                public void run() {
                    try {
                        while (true) {
                            Frames.Frame f = Frames.read(in);
                            if (f == null) {
                                break;
                            }
                            frames.add(f);
                        }
                    } catch (IOException e) {
                        // closed
                    }
                    eof = true;
                }
            }, "fake-ha-read");
            t.setDaemon(true);
            t.start();
        }

        synchronized void send(int type, byte[] payload) throws IOException {
            out.write(Frames.encode(type, payload));
            out.flush();
        }

        /** The next message of this type; earlier messages of other types are discarded. */
        Frames.Frame next(int type, long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (true) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) {
                    return null;
                }
                Frames.Frame f = frames.poll(left, TimeUnit.MILLISECONDS);
                if (f == null) {
                    return null;
                }
                if (f.type == type) {
                    return f;
                }
            }
        }

        boolean none(int type, long ms) throws InterruptedException {
            return next(type, ms) == null;
        }

        /** Round trip: everything the device sent before its answer has arrived afterwards. */
        boolean ping() throws Exception {
            send(Msg.PING_REQUEST, Msg.empty());
            return next(Msg.PING_RESPONSE, 3000) != null;
        }

        void drain() throws Exception {
            ping();
            Thread.sleep(50);
            frames.clear();
        }

        void close() {
            try {
                socket.close();
            } catch (IOException e) {
                // ignore
            }
        }
    }

    static final class Rig {
        final FakeMedia media = new FakeMedia();
        final EsphomeSatellite sat;
        final ApiServer server;
        final int port;

        Rig(int wakeMode) throws IOException {
            sat = new EsphomeSatellite("droid-dialogue-test", "Droid Dialogue Test", "02a1b2c3d4e5", "TestPhone", "1.0",
                    media, wakeMode, "hey phone");
            sat.requestTimeoutMs = 600;
            sat.maxListenMs = 700;
            sat.rearmDelayMs = 150;
            sat.rearmMaxDelayMs = 700;
            sat.healthyRunMs = 1500;
            sat.pipelineTimeoutMs = 2000;
            sat.playTimeoutMs = 3000;
            sat.start();
            server = new ApiServer(sat);
            port = server.start(0);
        }

        FakeHa connect() throws Exception {
            FakeHa ha = new FakeHa(port);
            ha.send(Msg.HELLO_REQUEST, Msg.hello("test-client", 1, 10));
            check(ha.next(Msg.HELLO_RESPONSE, 3000) != null, "hello answered");
            return ha;
        }

        FakeHa connectVoice() throws Exception {
            FakeHa ha = connect();
            ha.send(Msg.SUBSCRIBE_VOICE_ASSISTANT, Msg.subscribeVoice(true, Msg.SUBSCRIBE_API_AUDIO));
            check(ha.ping(), "voice subscription settled");
            return ha;
        }

        void close() {
            server.stop();
            sat.shutdown();
        }
    }

    static short[] chunk(int n, int seed) {
        short[] s = new short[n];
        for (int i = 0; i < n; i++) {
            s[i] = (short) (seed * 31 + i * 7 - 3000);
        }
        return s;
    }

    static byte[] le(short[] s) {
        byte[] b = new byte[s.length * 2];
        for (int i = 0; i < s.length; i++) {
            b[2 * i] = (byte) (s[i] & 0xff);
            b[2 * i + 1] = (byte) ((s[i] >> 8) & 0xff);
        }
        return b;
    }

    // ------------------------------------------------------------------ protobuf and framing

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i++) {
            sb.append(String.format("%02x", b[i] & 0xff));
        }
        return sb.toString();
    }

    static void testPb() {
        long[] values = {0, 1, 127, 128, 300, 16383, 16384, 0x7fffffffL, 0xffffffffL};
        for (int i = 0; i < values.length; i++) {
            byte[] b = new Pb.Writer().uint32(1, values[i]).toBytes();
            Pb.Reader r = new Pb.Reader(b);
            check(r.next() && r.field() == 1 && r.wire() == Pb.VARINT && r.uint() == values[i], "varint " + values[i]);
            check(!r.next(), "varint end " + values[i]);
        }
        check(hex(Msg.hello("aioesphomeapi", 1, 10)).equals("0a0d61696f657370686f6d656170691001180a"),
                "HelloRequest bytes " + hex(Msg.hello("aioesphomeapi", 1, 10)));
        check(hex(new Pb.Writer().float32(3, 1.0f).toBytes()).equals("1d0000803f"), "float is little endian fixed32");

        String text = "héllo wörld 日本";
        Pb.Writer inner = new Pb.Writer().string(1, text).uint32(2, 7);
        byte[] nested = new Pb.Writer().message(3, inner).string(4, "x").toBytes();
        Pb.Reader r = new Pb.Reader(nested);
        boolean ok = r.next() && r.field() == 3 && r.wire() == Pb.LEN;
        Pb.Reader in = ok ? r.message() : null;
        ok = ok && in.next() && in.string().equals(text) && in.next() && in.uint() == 7 && !in.next();
        check(ok && r.next() && r.field() == 4 && r.string().equals("x") && !r.next(), "nested message and utf-8 round trip");

        byte[][] bad = {
            {0x08, (byte) 0x80},                                  // varint cut short
            {0x0a, 0x05, 1, 2},                                   // length runs past the end
            {0x00, 0x01},                                         // field number 0
            {0x0b},                                               // wire type 3 (groups)
            {0x0a, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, 0x0f}, // huge length
            {0x0d, 1, 2},                                         // fixed32 cut short
        };
        for (int i = 0; i < bad.length; i++) {
            boolean threw = false;
            try {
                Pb.Reader br = new Pb.Reader(bad[i]);
                while (br.next()) {
                    // walking the fields validates them
                }
            } catch (IllegalArgumentException e) {
                threw = true;
            }
            check(threw, "malformed protobuf " + i + " is rejected cleanly");
        }

        // unknown fields are skipped
        byte[] withUnknown = new Pb.Writer().uint32(99, 5).string(98, "ignored").string(1, "client").uint32(2, 1).uint32(3, 10).toBytes();
        Msg.Hello h = Msg.parseHello(withUnknown);
        check(h.clientInfo.equals("client") && h.major == 1 && h.minor == 10, "unknown fields are skipped");

        // nothing a stranger sends may do anything but throw IllegalArgumentException
        Random rnd = new Random(42);
        int odd = 0;
        for (int i = 0; i < 3000; i++) {
            byte[] junk = new byte[rnd.nextInt(40)];
            rnd.nextBytes(junk);
            try {
                Msg.parseHello(junk);
                Msg.parseMediaCommand(junk);
                Msg.parseVoiceResponse(junk);
                Msg.parseVoiceEvent(junk);
                Msg.parseAnnounce(junk);
                Msg.parseSetConfig(junk);
                Msg.parseSubscribeLogs(junk);
                Msg.parseSubscribeVoice(junk);
            } catch (IllegalArgumentException e) {
                // fine
            } catch (RuntimeException e) {
                odd++;
            }
        }
        check(odd == 0, "random bytes never cause anything but IllegalArgumentException (" + odd + ")");
    }

    static void testFrames() throws Exception {
        check(Arrays.equals(Frames.encode(7, Msg.empty()), new byte[] {0, 0, 7}), "ping frame bytes");
        int[] types = {1, 7, 63, 106, 127, 128, 200, 300};
        int[] sizes = {0, 1, 127, 128, 1000, 70000};
        for (int ti = 0; ti < types.length; ti++) {
            for (int si = 0; si < sizes.length; si++) {
                byte[] payload = new byte[sizes[si]];
                for (int i = 0; i < payload.length; i++) {
                    payload[i] = (byte) (i * 13 + types[ti]);
                }
                byte[] f = Frames.encode(types[ti], payload);
                Frames.Frame r = Frames.read(new java.io.ByteArrayInputStream(f));
                check(r != null && r.type == types[ti] && Arrays.equals(r.payload, payload), "frame type " + types[ti] + " size " + sizes[si]);
            }
        }
        check(Frames.read(new java.io.ByteArrayInputStream(new byte[0])) == null, "clean end of stream gives null");

        byte[][] bad = {
            {0x01, 0x00, 0x07},                                   // Noise encrypted frame, which we do not speak
            {0x47, 0x45, 0x54, 0x20},                             // an HTTP request
            {0x00, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, 0x7f, 0x01}, // absurd size
            {0x00, 0x05, 0x07, 1, 2},                             // payload cut short
            {0x00, (byte) 0x80},                                  // size cut short
        };
        for (int i = 0; i < bad.length; i++) {
            boolean threw = false;
            try {
                Frames.read(new java.io.ByteArrayInputStream(bad[i]));
            } catch (IOException e) {
                threw = true;
            }
            check(threw, "bad frame " + i + " is an IOException");
        }
    }

    static void testMessages() {
        Msg.DeviceInfo d = new Msg.DeviceInfo();
        d.name = "node";
        d.friendlyName = "Friendly";
        d.macAddress = "AA:BB:CC:DD:EE:FF";
        d.esphomeVersion = "2025.10.0";
        d.compilationTime = "now";
        d.model = "Phone";
        d.manufacturer = "Droid Dialogue";
        d.voiceFlags = Msg.FEATURE_VOICE_ASSISTANT | Msg.FEATURE_API_AUDIO | Msg.FEATURE_ANNOUNCE;
        Msg.DeviceInfo p = Msg.parseDeviceInfo(Msg.deviceInfo(d));
        check(p.name.equals("node") && p.friendlyName.equals("Friendly") && p.macAddress.equals("AA:BB:CC:DD:EE:FF")
                && p.esphomeVersion.equals("2025.10.0") && p.model.equals("Phone") && p.manufacturer.equals("Droid Dialogue")
                && p.voiceFlags == d.voiceFlags, "device info round trip");

        Msg.MediaCommand c = new Msg.MediaCommand();
        c.key = 77;
        c.hasCommand = true;
        c.command = Msg.MP_PAUSE;
        c.hasVolume = true;
        c.volume = 0.25f;
        c.hasMediaUrl = true;
        c.mediaUrl = "http://ha/x.mp3";
        c.hasAnnouncement = true;
        c.announcement = true;
        Msg.MediaCommand pc = Msg.parseMediaCommand(Msg.mediaCommand(c));
        check(pc.key == 77 && pc.hasCommand && pc.command == Msg.MP_PAUSE && pc.hasVolume && pc.volume == 0.25f
                && pc.hasMediaUrl && pc.mediaUrl.equals("http://ha/x.mp3") && pc.announcement, "media command round trip");

        Msg.DeviceRequest vr = Msg.parseVoiceRequest(Msg.voiceRequest(true, "conv", 3, "okay"));
        check(vr.start && vr.conversationId.equals("conv") && vr.flags == 3 && vr.wakeWordPhrase.equals("okay")
                && vr.volumeMultiplier == 1.0f, "voice request round trip");

        Msg.VoiceEvent ve = Msg.parseVoiceEvent(Msg.voiceEvent(Msg.EVENT_TTS_END, "url", "http://ha/tts.mp3", "k", "v"));
        check(ve.type == Msg.EVENT_TTS_END && "http://ha/tts.mp3".equals(ve.data.get("url")) && "v".equals(ve.data.get("k")),
                "voice event round trip");

        Msg.Announce a = new Msg.Announce();
        a.mediaId = "m";
        a.text = "t";
        a.preannounceMediaId = "p";
        a.startConversation = true;
        Msg.Announce pa = Msg.parseAnnounce(Msg.announce(a));
        check(pa.mediaId.equals("m") && pa.text.equals("t") && pa.preannounceMediaId.equals("p") && pa.startConversation,
                "announce round trip");

        List<Msg.WakeWord> av = new ArrayList<Msg.WakeWord>();
        av.add(new Msg.WakeWord("a", "Alpha"));
        av.add(new Msg.WakeWord("b", "Beta"));
        List<String> act = new ArrayList<String>();
        act.add("a");
        Msg.ConfigResponse cr = Msg.parseConfigResponse(Msg.configResponse(av, act, 2));
        check(cr.available.size() == 2 && cr.available.get(1).id.equals("b") && cr.active.size() == 1 && cr.max == 2,
                "configuration response round trip");

        byte[] audio = Msg.voiceAudio(new byte[] {1, 2, 3, 4}, 1, 2);
        check(Arrays.equals(Msg.parseDeviceAudio(audio).data, new byte[] {2, 3}), "audio payload slice");
    }

    // ------------------------------------------------------------------ mDNS

    static byte[] dnsQuery(int id, String name, int type, int cls) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        o.write(id >> 8);
        o.write(id);
        o.write(0);
        o.write(0);
        o.write(0);
        o.write(1);
        for (int i = 0; i < 6; i++) {
            o.write(0);
        }
        String[] labels = name.split("\\.");
        for (int i = 0; i < labels.length; i++) {
            byte[] l = labels[i].getBytes(UTF8);
            o.write(l.length);
            o.write(l, 0, l.length);
        }
        o.write(0);
        o.write(type >> 8);
        o.write(type);
        o.write(cls >> 8);
        o.write(cls);
        return o.toByteArray();
    }

    static final class Rr {
        String name;
        int type;
        int ttl;
        byte[] rdata;
        String target = "";
        int port;
        final List<String> strings = new ArrayList<String>();
        String addr = "";
    }

    static final class Dns {
        int id;
        int flags;
        int qd;
        final List<Rr> answers = new ArrayList<Rr>();
        final List<Rr> extra = new ArrayList<Rr>();
    }

    static Dns parseDns(byte[] b, int len) {
        Dns d = new Dns();
        d.id = Mdns.u16(b, 0);
        d.flags = Mdns.u16(b, 2);
        d.qd = Mdns.u16(b, 4);
        int an = Mdns.u16(b, 6);
        int ar = Mdns.u16(b, 10);
        int pos = 12;
        for (int i = 0; i < d.qd; i++) {
            pos = Mdns.readName(b, len, pos, new StringBuilder()) + 4;
        }
        for (int i = 0; i < an + ar; i++) {
            Rr r = new Rr();
            StringBuilder n = new StringBuilder();
            pos = Mdns.readName(b, len, pos, n);
            r.name = n.toString();
            r.type = Mdns.u16(b, pos);
            r.ttl = (Mdns.u16(b, pos + 4) << 16) | Mdns.u16(b, pos + 6);
            int rl = Mdns.u16(b, pos + 8);
            pos += 10;
            r.rdata = Arrays.copyOfRange(b, pos, pos + rl);
            if (r.type == Mdns.TYPE_PTR) {
                StringBuilder t = new StringBuilder();
                Mdns.readName(b, len, pos, t);
                r.target = t.toString();
            } else if (r.type == Mdns.TYPE_SRV) {
                r.port = Mdns.u16(b, pos + 4);
                StringBuilder t = new StringBuilder();
                Mdns.readName(b, len, pos + 6, t);
                r.target = t.toString();
            } else if (r.type == Mdns.TYPE_TXT) {
                int p = pos;
                while (p < pos + rl) {
                    int l = b[p] & 0xff;
                    if (l > 0) {
                        r.strings.add(new String(b, p + 1, l, UTF8));
                    }
                    p += 1 + l;
                }
            } else if (r.type == Mdns.TYPE_A) {
                r.addr = (b[pos] & 0xff) + "." + (b[pos + 1] & 0xff) + "." + (b[pos + 2] & 0xff) + "." + (b[pos + 3] & 0xff);
            }
            pos += rl;
            (i < an ? d.answers : d.extra).add(r);
        }
        return d;
    }

    static Dns ask(DatagramSocket c, int port, byte[] q) throws IOException {
        c.send(new DatagramPacket(q, q.length, InetAddress.getByName("127.0.0.1"), port));
        byte[] buf = new byte[2000];
        DatagramPacket r = new DatagramPacket(buf, buf.length);
        try {
            c.receive(r);
        } catch (java.net.SocketTimeoutException e) {
            return null;
        }
        return parseDns(buf, r.getLength());
    }

    static Rr find(List<Rr> list, int type) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).type == type) {
                return list.get(i);
            }
        }
        return null;
    }

    static void testIdentity() {
        String mac = EsphomeSatellite.macFromId("3f2504e0-4f89-11d3-9a0c-0305e82c3301");
        check(mac.matches("[0-9a-f]{12}"), "MAC is 12 lowercase hex digits: " + mac);
        int first = Integer.parseInt(mac.substring(0, 2), 16);
        check((first & 1) == 0 && (first & 2) == 2, "MAC is unicast and locally administered");
        check(mac.equals(EsphomeSatellite.macFromId("3f2504e0-4f89-11d3-9a0c-0305e82c3301")), "MAC is stable for the same id");
        check(!mac.equals(EsphomeSatellite.macFromId("0f2504e0-4f89-11d3-9a0c-0305e82c3302")), "another id gives another MAC");
        check(EsphomeSatellite.macFromId("").matches("[0-9a-f]{12}"), "an empty id still gives a valid MAC");
        check(EsphomeSatellite.macFromId("zz-xx").matches("[0-9a-f]{12}"), "an id without hex digits still gives a valid MAC");
        check(EsphomeSatellite.macFromId(null).matches("[0-9a-f]{12}"), "a missing id still gives a valid MAC");
        check(EsphomeSatellite.formatMac(mac).matches("([0-9A-F]{2}:){5}[0-9A-F]{2}"), "DeviceInfo form of the MAC has colons and capitals");

        String name = EsphomeSatellite.nodeName("Sony Xperia E1", "02a1b2c3d4e5");
        check(name.equals("droid-dialogue-sony-xperia-e1-d4e5"), "node name from model and MAC: " + name);
        check(EsphomeSatellite.nodeName("", "02a1b2c3d4e5").equals("droid-dialogue-android-d4e5"), "empty model falls back");
        check(EsphomeSatellite.nodeName("  !! ", "02a1b2c3d4e5").equals("droid-dialogue-android-d4e5"), "model without letters falls back");
        String longName = EsphomeSatellite.nodeName("A Very Long Phone Model Name That Keeps Going", "02a1b2c3d4e5");
        check(longName.length() <= 40, "node name stays within 40 characters: " + longName);
        check(longName.matches("[a-z0-9-]+") && !longName.contains("--"), "node name has only lowercase letters, digits and single hyphens");
    }

    static void testMdns() throws Exception {
        Map<String, String> txt = new LinkedHashMap<String, String>();
        txt.put("friendly_name", "Droid Dialogue Test");
        txt.put("version", EsphomeSatellite.ESPHOME_VERSION);
        txt.put("mac", "02a1b2c3d4e5");
        txt.put("platform", "Android");
        Mdns m = new Mdns("droid-dialogue-test", 6053, txt, 0, false);
        int port = m.start();
        DatagramSocket c = new DatagramSocket();
        c.setSoTimeout(500);
        String inst = "droid-dialogue-test._esphomelib._tcp.local";
        String host = "droid-dialogue-test.local";

        Dns d = ask(c, port, dnsQuery(0x1234, Mdns.SERVICE, Mdns.TYPE_PTR, 1));
        check(d != null && d.id == 0x1234 && (d.flags & 0x8000) != 0 && d.qd == 1, "service query is answered with its id and question");
        Rr ptr = d == null ? null : find(d.answers, Mdns.TYPE_PTR);
        check(ptr != null && ptr.target.equals(inst), "PTR points at the instance");
        Rr srv = d == null ? null : find(d.extra, Mdns.TYPE_SRV);
        check(srv != null && srv.port == 6053 && srv.target.equals(host), "SRV carries the API port and the host name");
        Rr tx = d == null ? null : find(d.extra, Mdns.TYPE_TXT);
        check(tx != null && tx.strings.contains("mac=02a1b2c3d4e5") && tx.strings.contains("friendly_name=Droid Dialogue Test")
                && tx.strings.contains("version=" + EsphomeSatellite.ESPHOME_VERSION), "TXT carries mac, friendly_name and version");
        Rr a = d == null ? null : find(d.extra, Mdns.TYPE_A);
        check(a != null && a.addr.matches("\\d+\\.\\d+\\.\\d+\\.\\d+"), "A record carries an IPv4 address");
        check(ptr != null && ptr.ttl <= 10, "legacy resolvers get a short lifetime");

        d = ask(c, port, dnsQuery(1, "_ESPHOMELIB._tcp.LOCAL", Mdns.TYPE_PTR, 1));
        check(d != null && find(d.answers, Mdns.TYPE_PTR) != null, "names are matched without regard to case");
        d = ask(c, port, dnsQuery(2, inst, Mdns.TYPE_SRV, 1));
        check(d != null && find(d.answers, Mdns.TYPE_SRV) != null && find(d.extra, Mdns.TYPE_A) != null, "SRV query for the instance");
        d = ask(c, port, dnsQuery(3, inst, Mdns.TYPE_ANY, 1));
        check(d != null && find(d.answers, Mdns.TYPE_SRV) != null && find(d.answers, Mdns.TYPE_TXT) != null, "ANY query for the instance gives SRV and TXT");
        d = ask(c, port, dnsQuery(4, host, Mdns.TYPE_A, 1));
        check(d != null && find(d.answers, Mdns.TYPE_A) != null, "A query for the host");
        d = ask(c, port, dnsQuery(5, "_services._dns-sd._udp.local", Mdns.TYPE_PTR, 1));
        Rr meta = d == null ? null : find(d.answers, Mdns.TYPE_PTR);
        check(meta != null && meta.target.equals(Mdns.SERVICE), "service type enumeration lists _esphomelib._tcp");

        check(ask(c, port, dnsQuery(6, "_other._tcp.local", Mdns.TYPE_PTR, 1)) == null, "other services are not answered");
        check(ask(c, port, dnsQuery(7, "someone-else.local", Mdns.TYPE_A, 1)) == null, "other hosts are not answered");
        byte[] resp = dnsQuery(8, Mdns.SERVICE, Mdns.TYPE_PTR, 1);
        resp[2] = (byte) 0x84;
        check(ask(c, port, resp) == null, "responses are not answered");

        // damaged packets must not stop the responder
        c.send(new DatagramPacket(new byte[5], 5, InetAddress.getByName("127.0.0.1"), port));
        byte[] loop = dnsQuery(9, Mdns.SERVICE, Mdns.TYPE_PTR, 1);
        loop[12] = (byte) 0xC0;
        loop[13] = 12; // the name points at itself
        check(ask(c, port, loop) == null, "a compression pointer loop is ignored");
        byte[] cut = Arrays.copyOf(dnsQuery(10, Mdns.SERVICE, Mdns.TYPE_PTR, 1), 20);
        check(ask(c, port, cut) == null, "a truncated question is ignored");
        d = ask(c, port, dnsQuery(11, Mdns.SERVICE, Mdns.TYPE_PTR, 1));
        check(d != null && find(d.answers, Mdns.TYPE_PTR) != null, "still answering after damaged packets");

        // a second question written as a pointer to the first one
        byte[] two = new byte[0];
        byte[] one = dnsQuery(12, Mdns.SERVICE, Mdns.TYPE_PTR, 1);
        two = Arrays.copyOf(one, one.length + 6);
        two[5] = 2;
        two[one.length] = (byte) 0xC0;
        two[one.length + 1] = 12;
        two[one.length + 3] = (byte) Mdns.TYPE_PTR;
        two[one.length + 5] = 1;
        d = ask(c, port, two);
        check(d != null && d.qd == 2 && find(d.answers, Mdns.TYPE_PTR) != null, "compressed names in questions are understood");

        m.stop();
        Thread.sleep(300);
        check(ask(c, port, dnsQuery(13, Mdns.SERVICE, Mdns.TYPE_PTR, 1)) == null, "no answers after stop");
        c.close();
    }

    // ------------------------------------------------------------------ handshake and entities

    static void testHandshakeAndEntities() throws Exception {
        Rig rig = new Rig(EsphomeSatellite.WAKE_LOCAL);
        try {
            FakeHa ha = new FakeHa(rig.port);
            ha.send(Msg.HELLO_REQUEST, Msg.hello("aioesphomeapi 99", 1, 10));
            Frames.Frame f = ha.next(Msg.HELLO_RESPONSE, 3000);
            Msg.Hello hr = f == null ? null : Msg.parseHelloResponse(f.payload);
            check(hr != null && hr.major == EsphomeSatellite.API_MAJOR && hr.minor == EsphomeSatellite.API_MINOR
                    && hr.name.equals("droid-dialogue-test") && hr.clientInfo.startsWith("Droid Dialogue Satellite"),
                    "hello response names the device and the API level");

            ha.send(Msg.AUTHENTICATION_REQUEST, Msg.empty());
            check(ha.next(Msg.AUTHENTICATION_RESPONSE, 2000) != null, "authentication request (old clients) is accepted");

            ha.send(Msg.DEVICE_INFO_REQUEST, Msg.empty());
            f = ha.next(Msg.DEVICE_INFO_RESPONSE, 3000);
            Msg.DeviceInfo di = f == null ? null : Msg.parseDeviceInfo(f.payload);
            check(di != null && di.name.equals("droid-dialogue-test") && di.friendlyName.equals("Droid Dialogue Test")
                    && di.macAddress.equals("02:A1:B2:C3:D4:E5") && di.model.equals("TestPhone"), "device info identifies the phone");
            int want = Msg.FEATURE_VOICE_ASSISTANT | Msg.FEATURE_API_AUDIO | Msg.FEATURE_ANNOUNCE | Msg.FEATURE_START_CONVERSATION;
            check(di != null && di.voiceFlags == want, "voice features: assistant, API audio, announce, start conversation");
            check(di != null && (di.voiceFlags & Msg.FEATURE_SPEAKER) == 0, "no streamed speaker feature is claimed");

            ha.send(Msg.LIST_ENTITIES_REQUEST, Msg.empty());
            f = ha.next(Msg.LIST_ENTITIES_MEDIA_PLAYER, 3000);
            Msg.MediaPlayerInfo e = f == null ? null : Msg.parseListMediaPlayer(f.payload);
            check(e != null && e.objectId.equals("speaker") && e.name.equals("Speaker") && e.key == EsphomeSatellite.MEDIA_KEY,
                    "one media player entity");
            check(e != null && (e.featureFlags & Msg.MPF_PLAY_MEDIA) != 0 && (e.featureFlags & Msg.MPF_VOLUME_SET) != 0
                    && (e.featureFlags & Msg.MPF_MEDIA_ANNOUNCE) != 0 && (e.featureFlags & Msg.MPF_PAUSE) != 0
                    && (e.featureFlags & Msg.MPF_STOP) != 0, "media player features");
            check(ha.next(Msg.LIST_ENTITIES_DONE, 2000) != null, "entity list ends with Done");

            ha.send(Msg.SUBSCRIBE_STATES_REQUEST, Msg.empty());
            f = ha.next(Msg.MEDIA_PLAYER_STATE, 3000);
            Msg.MediaState st = f == null ? null : Msg.parseMediaState(f.payload);
            check(st != null && st.key == EsphomeSatellite.MEDIA_KEY && st.state == Msg.MP_STATE_IDLE
                    && Math.abs(st.volume - 0.4f) < 0.001f && !st.muted, "initial media player state");

            check(ha.ping(), "ping is answered");
            ha.send(Msg.SUBSCRIBE_HA_SERVICES_REQUEST, Msg.empty());
            ha.send(Msg.SUBSCRIBE_HA_STATES_REQUEST, Msg.empty());
            ha.send(1000, new Pb.Writer().uint32(1, 5).toBytes());
            check(ha.ping(), "unknown and uninteresting messages do not disturb the connection");

            ha.send(Msg.DISCONNECT_REQUEST, Msg.empty());
            check(ha.next(Msg.DISCONNECT_RESPONSE, 2000) != null, "disconnect is acknowledged");
            check(waitUntil(() -> ha.eof, 2000), "and the connection is closed afterwards");
            ha.close();
        } finally {
            rig.close();
        }

        // a phone without a media player lists no entity
        FakeMedia none = null;
        EsphomeSatellite bare = new EsphomeSatellite("bare", "Bare", "02a1b2c3d4e6", "P", "1", none, EsphomeSatellite.WAKE_LOCAL, "");
        bare.start();
        ApiServer srv = new ApiServer(bare);
        int port = srv.start(0);
        try {
            FakeHa ha = new FakeHa(port);
            ha.send(Msg.LIST_ENTITIES_REQUEST, Msg.empty());
            check(ha.next(Msg.LIST_ENTITIES_DONE, 3000) != null && ha.none(Msg.LIST_ENTITIES_MEDIA_PLAYER, 100),
                    "without a backend there is no media player entity");
            ha.close();
        } finally {
            srv.stop();
            bare.shutdown();
        }
    }

    // ------------------------------------------------------------------ media player

    static void testMediaPlayer() throws Exception {
        Rig rig = new Rig(EsphomeSatellite.WAKE_LOCAL);
        try {
            FakeHa ha = rig.connect();
            ha.send(Msg.SUBSCRIBE_STATES_REQUEST, Msg.empty());
            ha.drain();

            Msg.MediaCommand vol = new Msg.MediaCommand();
            vol.key = EsphomeSatellite.MEDIA_KEY;
            vol.hasVolume = true;
            vol.volume = 0.55f;
            ha.send(Msg.MEDIA_PLAYER_COMMAND, Msg.mediaCommand(vol));
            Frames.Frame f = ha.next(Msg.MEDIA_PLAYER_STATE, 2000);
            Msg.MediaState st = f == null ? null : Msg.parseMediaState(f.payload);
            check(rig.media.volume == 55 && st != null && Math.abs(st.volume - 0.55f) < 0.001f, "volume is set and reported");

            Msg.MediaCommand play = new Msg.MediaCommand();
            play.key = EsphomeSatellite.MEDIA_KEY;
            play.hasMediaUrl = true;
            play.mediaUrl = "http://ha.local:8123/api/tts_proxy/abc.mp3";
            play.hasAnnouncement = true;
            play.announcement = true;
            ha.send(Msg.MEDIA_PLAYER_COMMAND, Msg.mediaCommand(play));
            check(waitUntil(() -> rig.media.state == MediaBackend.PLAYING, 2000)
                    && rig.media.uri.equals(play.mediaUrl), "play_media loads the URL and plays it");
            boolean sawPlaying = false;
            long end = System.currentTimeMillis() + 2000;
            while (!sawPlaying && System.currentTimeMillis() < end) {
                f = ha.next(Msg.MEDIA_PLAYER_STATE, 300);
                sawPlaying = f != null && Msg.parseMediaState(f.payload).state == Msg.MP_STATE_PLAYING;
            }
            check(sawPlaying, "the playing state is pushed to Home Assistant");

            int[] cmds = {Msg.MP_PAUSE, Msg.MP_PLAY, Msg.MP_MUTE, Msg.MP_UNMUTE, Msg.MP_TOGGLE, Msg.MP_VOLUME_UP, Msg.MP_VOLUME_DOWN, Msg.MP_STOP};
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_PAUSE));
            check(waitUntil(() -> rig.media.state == MediaBackend.PAUSED, 2000), "pause");
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_PLAY));
            check(waitUntil(() -> rig.media.state == MediaBackend.PLAYING, 2000), "play resumes");
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_MUTE));
            check(waitUntil(() -> rig.media.muted, 2000), "mute");
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_UNMUTE));
            check(waitUntil(() -> !rig.media.muted, 2000), "unmute");
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_TOGGLE));
            check(waitUntil(() -> rig.media.state == MediaBackend.PAUSED, 2000), "toggle pauses a playing player");
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_TOGGLE));
            check(waitUntil(() -> rig.media.state == MediaBackend.PLAYING, 2000), "toggle plays a paused player");
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_VOLUME_UP));
            check(waitUntil(() -> rig.media.volume == 65, 2000), "volume up");
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_VOLUME_DOWN));
            check(waitUntil(() -> rig.media.volume == 55, 2000), "volume down");
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_STOP));
            check(waitUntil(() -> rig.media.state == MediaBackend.STOPPED, 2000), "stop");
            check(cmds.length == 8, "all commands exercised");

            // commands for other entities, and commands we do not support, change nothing
            Msg.MediaCommand other = new Msg.MediaCommand();
            other.key = 12345;
            other.hasCommand = true;
            other.command = Msg.MP_PLAY;
            ha.send(Msg.MEDIA_PLAYER_COMMAND, Msg.mediaCommand(other));
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_CLEAR_PLAYLIST));
            ha.send(Msg.MEDIA_PLAYER_COMMAND, cmd(Msg.MP_TURN_ON));
            check(ha.ping() && rig.media.state == MediaBackend.STOPPED, "other keys and unsupported commands are ignored");

            Msg.MediaCommand extreme = new Msg.MediaCommand();
            extreme.key = EsphomeSatellite.MEDIA_KEY;
            extreme.hasVolume = true;
            extreme.volume = 7f;
            ha.send(Msg.MEDIA_PLAYER_COMMAND, Msg.mediaCommand(extreme));
            check(waitUntil(() -> rig.media.volume == 100, 2000), "volume is clamped");

            // a URL that cannot be loaded is survived
            rig.media.failLoad = true;
            ha.send(Msg.MEDIA_PLAYER_COMMAND, Msg.mediaCommand(play));
            check(ha.ping(), "a failing player does not break the connection");
            rig.media.failLoad = false;
            ha.close();
        } finally {
            rig.close();
        }
    }

    static byte[] cmd(int command) {
        Msg.MediaCommand c = new Msg.MediaCommand();
        c.key = EsphomeSatellite.MEDIA_KEY;
        c.hasCommand = true;
        c.command = command;
        return Msg.mediaCommand(c);
    }

    // ------------------------------------------------------------------ voice: wake word on the phone

    static void testLocalWakeFlow() throws Exception {
        Rig rig = new Rig(EsphomeSatellite.WAKE_LOCAL);
        try {
            check(rig.sat.localWakeWord(), "local mode asks the microphone code to detect the wake word");
            check(!rig.sat.onWakeDetected("hey phone"), "no request without Home Assistant");
            FakeHa ha = rig.connectVoice();
            check(!rig.sat.isBusy(), "idle at first");

            check(rig.sat.onWakeDetected("hey phone"), "wake word starts a request");
            Frames.Frame f = ha.next(Msg.VOICE_ASSISTANT_REQUEST, 2000);
            Msg.DeviceRequest vr = f == null ? null : Msg.parseVoiceRequest(f.payload);
            check(vr != null && vr.start && vr.flags == Msg.REQUEST_USE_VAD && vr.wakeWordPhrase.equals("hey phone")
                    && vr.conversationId.length() == 0, "request: start, silence detection, the phrase, no wake word flag");
            check(rig.sat.isBusy() && !rig.sat.onWakeDetected("again"), "busy while a request runs");

            rig.sat.onMicChunk(chunk(480, 1), 480);
            check(ha.none(Msg.VOICE_ASSISTANT_AUDIO, 300), "no audio before Home Assistant accepted");

            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false));
            check(waitUntil(() -> "listening".equals(rig.sat.status.pipeline), 2000), "listening after the response");
            short[] pcm = chunk(480, 2);
            rig.sat.onMicChunk(pcm, 480);
            f = ha.next(Msg.VOICE_ASSISTANT_AUDIO, 2000);
            check(f != null && Arrays.equals(Msg.parseDeviceAudio(f.payload).data, le(pcm)), "microphone audio arrives as 16-bit little endian");

            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_RUN_START));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_STT_START));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_STT_VAD_START));
            ha.drain();
            rig.sat.onMicChunk(pcm, 480);
            check(ha.next(Msg.VOICE_ASSISTANT_AUDIO, 1000) != null, "audio keeps flowing while Home Assistant listens");

            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_STT_VAD_END));
            check(waitUntil(() -> "thinking".equals(rig.sat.status.pipeline), 2000), "end of speech: thinking");
            ha.drain();
            rig.sat.onMicChunk(pcm, 480);
            check(ha.none(Msg.VOICE_ASSISTANT_AUDIO, 300), "audio stops at the end of speech");

            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_INTENT_START));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_INTENT_END, "conversation_id", "c1", "continue_conversation", "0"));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_TTS_START));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_TTS_END, "url", "http://ha:8123/api/tts_proxy/x.mp3"));
            check(waitUntil(() -> rig.media.state == MediaBackend.PLAYING && rig.media.uri.endsWith("x.mp3"), 2000),
                    "the reply URL is played");
            check("speaking".equals(rig.sat.status.pipeline) && rig.sat.isBusy() && !rig.sat.onWakeDetected("x"), "busy while speaking");
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_RUN_END));
            Thread.sleep(150);
            check("speaking".equals(rig.sat.status.pipeline), "run end does not cut the reply short");
            rig.media.finish();
            check(waitUntil(() -> "idle".equals(rig.sat.status.pipeline) && !rig.sat.isBusy(), 2000), "idle after the reply");

            // an error from Home Assistant, then a new try
            check(rig.sat.onWakeDetected("hey phone"), "second request");
            ha.next(Msg.VOICE_ASSISTANT_REQUEST, 2000);
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, true));
            check(waitUntil(() -> "idle".equals(rig.sat.status.pipeline) && !rig.sat.isBusy(), 2000), "a refused request ends cleanly");

            // end of transcription alone is enough to stop the microphone
            check(rig.sat.onWakeDetected("hey phone"), "third request");
            ha.next(Msg.VOICE_ASSISTANT_REQUEST, 2000);
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false));
            waitUntil(() -> "listening".equals(rig.sat.status.pipeline), 2000);
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_STT_END, "text", "turn on the light"));
            check(waitUntil(() -> "thinking".equals(rig.sat.status.pipeline), 2000), "stt-end also stops listening");
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_RUN_END));
            check(waitUntil(() -> !rig.sat.isBusy(), 2000), "run end with nothing to play ends the request");

            // Home Assistant never answers
            check(rig.sat.onWakeDetected("hey phone"), "fourth request");
            check(waitUntil(() -> !rig.sat.isBusy(), 3000), "an unanswered request times out");

            // listening for too long is cut off with a stop request
            ha.drain(); // the unanswered request above is still in the queue
            check(rig.sat.onWakeDetected("hey phone"), "fifth request");
            ha.next(Msg.VOICE_ASSISTANT_REQUEST, 2000);
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false));
            f = ha.next(Msg.VOICE_ASSISTANT_REQUEST, 3000);
            vr = f == null ? null : Msg.parseVoiceRequest(f.payload);
            check(vr != null && !vr.start, "listening for too long: the phone sends a stop request");
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_RUN_END));
            check(waitUntil(() -> !rig.sat.isBusy(), 2000), "and goes back to idle");

            // Home Assistant wants to continue the conversation
            check(rig.sat.onWakeDetected("hey phone"), "sixth request");
            ha.next(Msg.VOICE_ASSISTANT_REQUEST, 2000);
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false));
            waitUntil(() -> "listening".equals(rig.sat.status.pipeline), 2000);
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_STT_VAD_END));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_INTENT_END, "conversation_id", "conv-9", "continue_conversation", "1"));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_TTS_END, "url", "http://ha/q.mp3"));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_RUN_END));
            check(waitUntil(() -> rig.media.state == MediaBackend.PLAYING && rig.media.uri.endsWith("q.mp3"), 2000), "question is spoken");
            ha.drain();
            rig.media.finish();
            f = ha.next(Msg.VOICE_ASSISTANT_REQUEST, 3000);
            vr = f == null ? null : Msg.parseVoiceRequest(f.payload);
            check(vr != null && vr.start && vr.conversationId.equals("conv-9") && (vr.flags & Msg.REQUEST_USE_WAKE_WORD) == 0,
                    "after the question the phone listens again, in the same conversation, without a wake word");
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, true));
            waitUntil(() -> !rig.sat.isBusy(), 2000);

            // losing Home Assistant in the middle of a reply
            check(rig.sat.onWakeDetected("hey phone"), "seventh request");
            ha.next(Msg.VOICE_ASSISTANT_REQUEST, 2000);
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_TTS_END, "url", "http://ha/long.mp3"));
            check(waitUntil(() -> rig.media.state == MediaBackend.PLAYING && rig.media.uri.endsWith("long.mp3"), 2000), "reply playing");
            ha.close();
            check(waitUntil(() -> !rig.sat.isBusy(), 3000) && rig.media.state != MediaBackend.PLAYING,
                    "a lost connection stops the request and the sound");
            check(!rig.sat.status.connected, "status shows nobody connected");
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ voice: wake word in Home Assistant

    static void testHomeAssistantWakeFlow() throws Exception {
        Rig rig = new Rig(EsphomeSatellite.WAKE_HOME_ASSISTANT);
        try {
            check(!rig.sat.localWakeWord(), "Home Assistant mode switches the local detector off");
            FakeHa ha = rig.connectVoice();
            Frames.Frame f = ha.next(Msg.VOICE_ASSISTANT_REQUEST, 3000);
            Msg.DeviceRequest vr = f == null ? null : Msg.parseVoiceRequest(f.payload);
            check(vr != null && vr.start && vr.flags == (Msg.REQUEST_USE_VAD | Msg.REQUEST_USE_WAKE_WORD)
                    && vr.wakeWordPhrase.length() == 0, "the phone opens a pipeline that starts at the wake word stage");

            rig.sat.onMicChunk(chunk(480, 3), 480);
            check(ha.none(Msg.VOICE_ASSISTANT_AUDIO, 200), "nothing is sent before Home Assistant accepted");
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false));
            check(waitUntil(() -> "waiting for wake word".equals(rig.sat.status.pipeline), 2000), "waiting for the wake word");
            short[] pcm = chunk(480, 4);
            rig.sat.onMicChunk(pcm, 480);
            f = ha.next(Msg.VOICE_ASSISTANT_AUDIO, 2000);
            check(f != null && Arrays.equals(Msg.parseDeviceAudio(f.payload).data, le(pcm)), "the microphone is streamed while waiting");

            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_RUN_START));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_WAKE_WORD_START));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_ERROR, "code", "wake-word-timeout", "message", "x"));
            ha.ping();
            check("waiting for wake word".equals(rig.sat.status.pipeline), "a wake word timeout is not an error");
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_WAKE_WORD_END, "wake_word_phrase", "okay nabu"));
            check(waitUntil(() -> "listening".equals(rig.sat.status.pipeline), 2000), "wake word heard: listening");
            ha.drain();
            rig.sat.onMicChunk(pcm, 480);
            check(ha.next(Msg.VOICE_ASSISTANT_AUDIO, 1000) != null, "audio goes on after the wake word");
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_STT_VAD_END));
            check(waitUntil(() -> "thinking".equals(rig.sat.status.pipeline), 2000), "end of speech");
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_TTS_END, "url", "http://ha/answer.mp3"));
            check(waitUntil(() -> rig.media.state == MediaBackend.PLAYING, 2000), "answer plays");
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_RUN_END));
            ha.drain();
            check(ha.none(Msg.VOICE_ASSISTANT_REQUEST, 500), "no new pipeline while the answer plays");
            rig.media.finish();
            f = ha.next(Msg.VOICE_ASSISTANT_REQUEST, 3000);
            vr = f == null ? null : Msg.parseVoiceRequest(f.payload);
            check(vr != null && vr.start && (vr.flags & Msg.REQUEST_USE_WAKE_WORD) != 0, "after the answer the phone waits for the wake word again");

            // Home Assistant ends the run at once, over and over: slow down
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false));
            long t0 = System.currentTimeMillis();
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_RUN_END));
            f = ha.next(Msg.VOICE_ASSISTANT_REQUEST, 3000);
            long dt = System.currentTimeMillis() - t0;
            check(f != null && dt >= 450, "a run that ends immediately is retried after a pause, not in a tight loop (" + dt + " ms)");

            // Home Assistant has no wake word engine: stop trying, say why
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_ERROR, "code", "wake-engine-missing", "message", "none"));
            ha.send(Msg.VOICE_ASSISTANT_EVENT, Msg.voiceEvent(Msg.EVENT_RUN_END));
            check(ha.none(Msg.VOICE_ASSISTANT_REQUEST, 1800), "without a wake word engine the phone stops asking");
            check(rig.sat.problem().contains("openWakeWord"), "and says what to do: " + rig.sat.problem());
            ha.send(Msg.SUBSCRIBE_VOICE_ASSISTANT, Msg.subscribeVoice(true, Msg.SUBSCRIBE_API_AUDIO));
            check(ha.next(Msg.VOICE_ASSISTANT_REQUEST, 3000) != null && rig.sat.problem().length() == 0, "subscribing again tries again");

            // the talk button while Home Assistant waits for the wake word
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false));
            waitUntil(() -> "waiting for wake word".equals(rig.sat.status.pipeline), 2000);
            ha.drain();
            check(rig.sat.onWakeDetected("manual"), "talk now is accepted");
            f = ha.next(Msg.VOICE_ASSISTANT_REQUEST, 2000);
            vr = f == null ? null : Msg.parseVoiceRequest(f.payload);
            check(vr != null && !vr.start, "the waiting pipeline is stopped");
            f = ha.next(Msg.VOICE_ASSISTANT_REQUEST, 2000);
            vr = f == null ? null : Msg.parseVoiceRequest(f.payload);
            check(vr != null && vr.start && (vr.flags & Msg.REQUEST_USE_WAKE_WORD) == 0 && vr.wakeWordPhrase.equals("manual"),
                    "and a request without the wake word stage starts");

            // music from Home Assistant keeps the phone from listening
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, true));
            waitUntil(() -> !rig.sat.isBusy(), 3000);
            Msg.MediaCommand play = new Msg.MediaCommand();
            play.key = EsphomeSatellite.MEDIA_KEY;
            play.hasMediaUrl = true;
            play.mediaUrl = "http://ha/music.mp3";
            ha.send(Msg.MEDIA_PLAYER_COMMAND, Msg.mediaCommand(play));
            waitUntil(() -> rig.media.state == MediaBackend.PLAYING, 2000);
            ha.drain();
            check(ha.none(Msg.VOICE_ASSISTANT_REQUEST, 1500), "no listening while Home Assistant plays media");
            rig.media.finish();
            check(ha.next(Msg.VOICE_ASSISTANT_REQUEST, 3000) != null, "listening resumes when the media ends");
            ha.close();
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ announcements

    static void testAnnounce() throws Exception {
        Rig rig = new Rig(EsphomeSatellite.WAKE_LOCAL);
        try {
            FakeHa ha = rig.connectVoice();
            Msg.Announce a = new Msg.Announce();
            a.mediaId = "http://ha/announce.mp3";
            a.preannounceMediaId = "http://ha/chime.mp3";
            a.text = "Dinner is ready";
            ha.send(Msg.VOICE_ASSISTANT_ANNOUNCE_REQUEST, Msg.announce(a));
            check(waitUntil(() -> rig.media.state == MediaBackend.PLAYING && rig.media.uri.endsWith("chime.mp3"), 2000), "the chime plays first");
            check(rig.sat.isBusy(), "busy while announcing");
            check(ha.none(Msg.VOICE_ASSISTANT_ANNOUNCE_FINISHED, 300), "not finished after the chime");
            rig.media.finish();
            check(waitUntil(() -> rig.media.state == MediaBackend.PLAYING && rig.media.uri.endsWith("announce.mp3"), 2000), "then the announcement");
            check(ha.none(Msg.VOICE_ASSISTANT_ANNOUNCE_FINISHED, 300), "not finished before it ended");
            rig.media.finish();
            Frames.Frame f = ha.next(Msg.VOICE_ASSISTANT_ANNOUNCE_FINISHED, 2000);
            check(f != null && Msg.parseAnnounceFinished(f.payload), "Home Assistant is told the announcement is done");
            check(waitUntil(() -> !rig.sat.isBusy(), 2000), "idle afterwards");
            check(ha.none(Msg.VOICE_ASSISTANT_REQUEST, 400), "no conversation was asked for");

            // with start_conversation the phone listens afterwards
            a.startConversation = true;
            ha.send(Msg.VOICE_ASSISTANT_ANNOUNCE_REQUEST, Msg.announce(a));
            waitUntil(() -> rig.media.state == MediaBackend.PLAYING, 2000);
            rig.media.finish();
            waitUntil(() -> rig.media.state == MediaBackend.PLAYING && rig.media.uri.endsWith("announce.mp3"), 2000);
            rig.media.finish();
            check(ha.next(Msg.VOICE_ASSISTANT_ANNOUNCE_FINISHED, 2000) != null, "finished again");
            f = ha.next(Msg.VOICE_ASSISTANT_REQUEST, 3000);
            Msg.DeviceRequest vr = f == null ? null : Msg.parseVoiceRequest(f.payload);
            check(vr != null && vr.start && (vr.flags & Msg.REQUEST_USE_WAKE_WORD) == 0, "start_conversation: the phone starts listening");
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, true));
            waitUntil(() -> !rig.sat.isBusy(), 2000);

            // text only, nothing to play
            Msg.Announce empty = new Msg.Announce();
            empty.text = "nothing to play";
            ha.send(Msg.VOICE_ASSISTANT_ANNOUNCE_REQUEST, Msg.announce(empty));
            f = ha.next(Msg.VOICE_ASSISTANT_ANNOUNCE_FINISHED, 2000);
            check(f != null && Msg.parseAnnounceFinished(f.payload), "an announcement without media is finished at once");

            // media that cannot be played
            rig.media.failLoad = true;
            a.startConversation = false;
            ha.send(Msg.VOICE_ASSISTANT_ANNOUNCE_REQUEST, Msg.announce(a));
            f = ha.next(Msg.VOICE_ASSISTANT_ANNOUNCE_FINISHED, 3000);
            check(f != null && !Msg.parseAnnounceFinished(f.payload), "a failed announcement is reported as failed");
            rig.media.failLoad = false;
            check(waitUntil(() -> !rig.sat.isBusy(), 2000), "and the phone recovers");

            // an announcement interrupts a request that is listening
            check(rig.sat.onWakeDetected("hey phone"), "request started");
            ha.next(Msg.VOICE_ASSISTANT_REQUEST, 2000);
            ha.send(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false));
            waitUntil(() -> "listening".equals(rig.sat.status.pipeline), 2000);
            ha.send(Msg.VOICE_ASSISTANT_ANNOUNCE_REQUEST, Msg.announce(a));
            f = ha.next(Msg.VOICE_ASSISTANT_REQUEST, 2000);
            vr = f == null ? null : Msg.parseVoiceRequest(f.payload);
            check(vr != null && !vr.start, "the listening request is stopped first");
            check(waitUntil(() -> rig.media.state == MediaBackend.PLAYING, 2000), "then the announcement plays");
            rig.media.finish();
            waitUntil(() -> rig.media.state == MediaBackend.PLAYING, 2000);
            rig.media.finish();
            check(ha.next(Msg.VOICE_ASSISTANT_ANNOUNCE_FINISHED, 2000) != null, "and is reported finished");
            ha.close();
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ configuration and logs

    static void testConfigAndLogs() throws Exception {
        Rig local = new Rig(EsphomeSatellite.WAKE_LOCAL);
        try {
            FakeHa ha = local.connect();
            ha.send(Msg.VOICE_ASSISTANT_CONFIG_REQUEST, new Pb.Writer().toBytes());
            Frames.Frame f = ha.next(Msg.VOICE_ASSISTANT_CONFIG_RESPONSE, 2000);
            Msg.ConfigResponse cr = f == null ? null : Msg.parseConfigResponse(f.payload);
            check(cr != null && cr.available.size() == 1 && cr.available.get(0).id.equals("phone")
                    && cr.available.get(0).name.equals("hey phone") && cr.active.size() == 1 && cr.max == 1,
                    "local mode offers the phone's own wake word");
            ha.send(Msg.VOICE_ASSISTANT_SET_CONFIG, Msg.setConfig(Arrays.asList("phone")));
            check(ha.ping(), "choosing the wake word is accepted");

            ha.send(Msg.SUBSCRIBE_LOGS_REQUEST, Msg.subscribeLogs(Msg.LOG_VERY_VERBOSE, false));
            f = ha.next(Msg.SUBSCRIBE_LOGS_RESPONSE, 2000);
            check(f != null && Msg.parseLogLine(f.payload).message.contains("droid-dialogue-test"), "the log starts with a greeting");
            check(Dbg.tap != null, "the log viewer is attached");
            Dbg.d("test line 42");
            f = ha.next(Msg.SUBSCRIBE_LOGS_RESPONSE, 2000);
            Msg.LogLine ll = f == null ? null : Msg.parseLogLine(f.payload);
            check(ll != null && ll.message.contains("test line 42") && ll.level == Msg.LOG_INFO, "app log lines reach the viewer");
            ha.close();
            check(waitUntil(() -> Dbg.tap == null, 2000), "the log viewer is detached when the last viewer leaves");
        } finally {
            local.close();
        }

        Rig remote = new Rig(EsphomeSatellite.WAKE_HOME_ASSISTANT);
        try {
            FakeHa ha = remote.connect();
            ha.send(Msg.VOICE_ASSISTANT_CONFIG_REQUEST, new Pb.Writer().toBytes());
            Frames.Frame f = ha.next(Msg.VOICE_ASSISTANT_CONFIG_RESPONSE, 2000);
            Msg.ConfigResponse cr = f == null ? null : Msg.parseConfigResponse(f.payload);
            check(cr != null && cr.available.isEmpty() && cr.active.isEmpty() && cr.max == 0, "Home Assistant mode offers no wake words of its own");
            ha.close();
        } finally {
            remote.close();
        }
    }

    // ------------------------------------------------------------------ hostile and clumsy clients

    static void testRobustness() throws Exception {
        Rig rig = new Rig(EsphomeSatellite.WAKE_LOCAL);
        try {
            FakeHa good = rig.connect();
            byte[][] hostile = {
                {0x47, 0x45, 0x54, 0x20, 0x2f},                          // an HTTP request
                {0x01, 0x00, 0x07},                                      // a Noise encrypted frame
                {0x00, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0x7f, 0x07}, // a huge frame
            };
            for (int i = 0; i < hostile.length; i++) {
                final Socket s = new Socket("127.0.0.1", rig.port);
                s.getOutputStream().write(hostile[i]);
                s.getOutputStream().flush();
                s.setSoTimeout(2000);
                int r;
                try {
                    r = s.getInputStream().read();
                } catch (IOException e) {
                    r = -1;
                }
                check(r == -1, "hostile input " + i + " gets the connection closed");
                s.close();
            }
            check(good.ping(), "other clients are not affected");

            good.send(Msg.HELLO_REQUEST, new byte[] {0x0a, 0x7f});
            good.send(Msg.MEDIA_PLAYER_COMMAND, new byte[] {0x1a, 0x64});
            good.send(Msg.VOICE_ASSISTANT_EVENT, new byte[] {0x12, 0x50, 1});
            good.send(Msg.VOICE_ASSISTANT_ANNOUNCE_REQUEST, new byte[] {(byte) 0xff});
            check(good.ping(), "damaged messages are survived");

            // seven clients: the seventh is refused
            List<Socket> socks = new ArrayList<Socket>();
            for (int i = 0; i < 5; i++) {
                socks.add(new Socket("127.0.0.1", rig.port));
            }
            Thread.sleep(200);
            Socket seventh = new Socket("127.0.0.1", rig.port);
            seventh.setSoTimeout(2000);
            int r;
            try {
                r = seventh.getInputStream().read();
            } catch (IOException e) {
                r = -1;
            }
            check(r == -1, "the number of clients is limited");
            check(good.ping(), "the first client keeps working");
            seventh.close();
            for (int i = 0; i < socks.size(); i++) {
                socks.get(i).close();
            }
            good.close();

            // a client that stops reading must not hold up the microphone
            Socket stalled = new Socket("127.0.0.1", rig.port);
            OutputStream so = stalled.getOutputStream();
            so.write(Frames.encode(Msg.SUBSCRIBE_VOICE_ASSISTANT, Msg.subscribeVoice(true, Msg.SUBSCRIBE_API_AUDIO)));
            so.flush();
            Thread.sleep(200);
            check(rig.sat.onWakeDetected("hey phone"), "request on a client that will not read");
            so.write(Frames.encode(Msg.VOICE_ASSISTANT_RESPONSE, Msg.voiceResponse(0, false)));
            so.flush();
            waitUntil(() -> "listening".equals(rig.sat.status.pipeline), 2000);
            short[] pcm = chunk(480, 5);
            long t0 = System.currentTimeMillis();
            for (int i = 0; i < 20000; i++) {
                rig.sat.onMicChunk(pcm, 480);
            }
            long dt = System.currentTimeMillis() - t0;
            check(dt < 3000, "20000 chunks to a client that does not read take " + dt + " ms, the microphone thread is never blocked");
            stalled.close();

            // shutting down closes everything
            FakeHa last = rig.connect();
            rig.sat.shutdown();
            check(waitUntil(() -> last.eof, 2000), "shutdown closes the connections");
            last.close();
        } finally {
            rig.close();
        }
    }
}
