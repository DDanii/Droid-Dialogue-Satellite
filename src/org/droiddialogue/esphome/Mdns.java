package org.droiddialogue.esphome;

import org.droiddialogue.core.Dbg;
import org.droiddialogue.core.NetUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Makes the phone show up as an ESPHome device: advertises "_esphomelib._tcp" with the TXT records
 * Home Assistant reads (mac, version, friendly_name...) over multicast DNS, and answers queries for it.
 * NsdManager is not used because it cannot publish TXT records before Android 5, and Home Assistant
 * needs the "mac" record to adopt the device.
 *
 * Known gaps, on purpose: no probing for name conflicts (the name contains part of the MAC address),
 * no known-answer suppression, IPv4 only.
 */
public final class Mdns {
    public static final String GROUP = "224.0.0.251";
    public static final int STANDARD_PORT = 5353;
    public static final String SERVICE = "_esphomelib._tcp.local";
    static final String META = "_services._dns-sd._udp.local";

    public static final int TYPE_A = 1;
    public static final int TYPE_PTR = 12;
    public static final int TYPE_TXT = 16;
    public static final int TYPE_SRV = 33;
    public static final int TYPE_ANY = 255;
    static final int FLUSH = 0x8000;
    static final int TTL_LONG = 4500;
    static final int TTL_SHORT = 120;
    static final long REANNOUNCE_MS = 5 * 60 * 1000L;
    static final long IP_CHECK_MS = 20 * 1000L;

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final String instance;
    private final String instanceFqdn;
    private final String hostFqdn;
    private final int apiPort;
    private final Map<String, String> txt;
    private final int port;
    private final boolean multicast;

    private volatile MulticastSocket socket;
    private volatile boolean running;
    private long lastMulticastReply;

    /**
     * @param instance  node name; also used as the host name ("name.local")
     * @param txt       TXT record entries in the order to publish them
     * @param port      UDP port to listen on (5353, or 0 for tests)
     * @param multicast join the group and announce; false for tests on loopback
     */
    public Mdns(String instance, int apiPort, Map<String, String> txt, int port, boolean multicast) {
        this.instance = instance;
        this.instanceFqdn = instance + "." + SERVICE;
        this.hostFqdn = instance + ".local";
        this.apiPort = apiPort;
        this.txt = new LinkedHashMap<String, String>(txt);
        this.port = port;
        this.multicast = multicast;
    }

    public String instanceName() {
        return instanceFqdn;
    }

    public String hostName() {
        return hostFqdn;
    }

    /** Starts answering and announcing. Returns the UDP port in use. */
    public int start() throws IOException {
        MulticastSocket ms = new MulticastSocket(null);
        ms.setReuseAddress(true);
        ms.bind(new InetSocketAddress(port));
        if (multicast) {
            joinGroups(ms);
            ms.setTimeToLive(255);
        }
        socket = ms;
        running = true;
        final MulticastSocket fs = ms;
        Thread t = new Thread(new Runnable() {
            public void run() {
                listen(fs);
            }
        }, "mdns-listen");
        t.setDaemon(true);
        t.start();
        if (multicast) {
            Thread n = new Thread(new Runnable() {
                public void run() {
                    announceLoop();
                }
            }, "mdns-announce");
            n.setDaemon(true);
            n.start();
        }
        return ms.getLocalPort();
    }

    private void joinGroups(MulticastSocket ms) throws IOException {
        InetAddress group = InetAddress.getByName(GROUP);
        boolean joined = false;
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                try {
                    if (usable(ni)) {
                        ms.joinGroup(new InetSocketAddress(group, ms.getLocalPort()), ni);
                        joined = true;
                    }
                } catch (IOException e) {
                    Dbg.d("mDNS: cannot join on " + ni.getName() + ": " + e);
                }
            }
        } catch (IOException e) {
            Dbg.d("mDNS: cannot list interfaces: " + e);
        }
        if (!joined) {
            ms.joinGroup(group);
        }
    }

    private static boolean usable(NetworkInterface ni) throws IOException {
        return ni.isUp() && !ni.isLoopback() && ni.supportsMulticast() && ipv4Of(ni) != null;
    }

    private static String ipv4Of(NetworkInterface ni) {
        List<InterfaceAddress> list = ni.getInterfaceAddresses();
        if (list == null) {
            return null;
        }
        for (int i = 0; i < list.size(); i++) {
            InetAddress a = list.get(i).getAddress();
            if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                return a.getHostAddress();
            }
        }
        return null;
    }

    /** Says goodbye (in the background, this may be called on the UI thread) and closes the socket. */
    public void stop() {
        running = false;
        final MulticastSocket ms = socket;
        socket = null;
        Thread t = new Thread(new Runnable() {
            public void run() {
                if (multicast && ms != null) {
                    try {
                        announce(ms, 0);
                    } catch (Exception e) {
                        // best effort
                    }
                }
                if (ms != null) {
                    ms.close();
                }
            }
        }, "mdns-stop");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ announcing

    private void announceLoop() {
        String lastIps = "";
        long lastAt = 0;
        int quick = 0;
        while (running) {
            long now = System.currentTimeMillis();
            String ips = ipSignature();
            if (quick < 3 || !ips.equals(lastIps) || now - lastAt >= REANNOUNCE_MS) {
                MulticastSocket ms = socket;
                if (ms == null) {
                    return;
                }
                try {
                    announce(ms, TTL_LONG);
                } catch (Exception e) {
                    Dbg.d("mDNS: announce failed: " + e);
                }
                lastIps = ips;
                lastAt = now;
            }
            long wait = quick < 2 ? 1000 : IP_CHECK_MS;
            quick++;
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static String ipSignature() {
        StringBuilder sb = new StringBuilder();
        List<String> ips = NetUtil.localIPv4();
        for (int i = 0; i < ips.size(); i++) {
            sb.append(ips.get(i)).append(';');
        }
        return sb.toString();
    }

    /** One unsolicited response per usable interface, carrying that interface's address. */
    private void announce(MulticastSocket ms, int ttl) throws IOException {
        InetAddress group = InetAddress.getByName(GROUP);
        Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
        while (en != null && en.hasMoreElements()) {
            NetworkInterface ni = en.nextElement();
            if (!usable(ni)) {
                continue;
            }
            String ip = ipv4Of(ni);
            List<Rec> all = new ArrayList<Rec>();
            all.add(ptr(ttl));
            all.add(srv(ttl == 0 ? 0 : TTL_SHORT));
            all.add(txtRec(ttl));
            all.add(addr(ip, ttl == 0 ? 0 : TTL_SHORT));
            byte[] data = build(0, null, all, new ArrayList<Rec>());
            synchronized (this) {
                try {
                    ms.setNetworkInterface(ni);
                    ms.send(new DatagramPacket(data, data.length, group, STANDARD_PORT));
                } catch (IOException e) {
                    Dbg.d("mDNS: cannot announce on " + ni.getName() + ": " + e);
                }
            }
        }
    }

    // ------------------------------------------------------------------ answering

    private void listen(MulticastSocket ms) {
        byte[] buf = new byte[9000];
        while (running) {
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            try {
                ms.receive(p);
            } catch (IOException e) {
                if (running) {
                    Dbg.d("mDNS: receive failed: " + e);
                }
                return;
            }
            try {
                handle(ms, p);
            } catch (RuntimeException e) {
                Dbg.d("mDNS: bad packet from " + p.getAddress() + ": " + e);
            } catch (IOException e) {
                Dbg.d("mDNS: cannot answer: " + e);
            }
        }
    }

    private void handle(MulticastSocket ms, DatagramPacket p) throws IOException {
        Query q = Query.parse(p.getData(), p.getLength());
        if (q == null || q.questions.isEmpty()) {
            return; // a response (maybe our own) or nothing to answer
        }
        String ip = NetUtil.localIpFor(p.getAddress());
        List<Rec> answers = new ArrayList<Rec>();
        List<Rec> extra = new ArrayList<Rec>();
        boolean wantsUnicast = false;
        for (int i = 0; i < q.questions.size(); i++) {
            Question k = q.questions.get(i);
            collect(k, ip, answers, extra);
            if ((k.cls & FLUSH) != 0) {
                wantsUnicast = true;
            }
        }
        if (answers.isEmpty()) {
            return;
        }
        boolean legacy = p.getPort() != STANDARD_PORT;
        if (legacy) {
            // a plain DNS resolver, it wants the same id, the question, and a short lifetime
            capTtl(answers);
            capTtl(extra);
            byte[] data = build(q.id, q, answers, extra);
            ms.send(new DatagramPacket(data, data.length, p.getAddress(), p.getPort()));
            return;
        }
        byte[] data = build(0, null, answers, extra);
        if (wantsUnicast || !multicast) {
            ms.send(new DatagramPacket(data, data.length, p.getAddress(), p.getPort()));
            return;
        }
        long now = System.currentTimeMillis();
        synchronized (this) {
            if (now - lastMulticastReply < 250) {
                return; // do not answer the same burst of queries twice
            }
            lastMulticastReply = now;
            try {
                NetworkInterface ni = NetworkInterface.getByInetAddress(InetAddress.getByName(ip));
                if (ni != null) {
                    ms.setNetworkInterface(ni);
                }
            } catch (IOException e) {
                // send on the default interface
            }
            ms.send(new DatagramPacket(data, data.length, InetAddress.getByName(GROUP), STANDARD_PORT));
        }
    }

    private static void capTtl(List<Rec> list) {
        for (int i = 0; i < list.size(); i++) {
            Rec r = list.get(i);
            r.ttl = Math.min(r.ttl, 10);
        }
    }

    private void collect(Question k, String ip, List<Rec> answers, List<Rec> extra) {
        int type = k.type;
        int cls = k.cls & 0x7fff;
        if (cls != 1 && cls != 255) {
            return;
        }
        String name = k.name.toLowerCase(java.util.Locale.US);
        if (name.equals(SERVICE) && (type == TYPE_PTR || type == TYPE_ANY)) {
            answers.add(ptr(TTL_LONG));
            extra.add(srv(TTL_SHORT));
            extra.add(txtRec(TTL_LONG));
            extra.add(addr(ip, TTL_SHORT));
        } else if (name.equals(META) && (type == TYPE_PTR || type == TYPE_ANY)) {
            answers.add(new Rec(META, TYPE_PTR, 1, TTL_LONG, encodeName(SERVICE)));
        } else if (name.equals(instanceFqdn.toLowerCase(java.util.Locale.US))) {
            if (type == TYPE_SRV || type == TYPE_ANY) {
                answers.add(srv(TTL_SHORT));
            }
            if (type == TYPE_TXT || type == TYPE_ANY) {
                answers.add(txtRec(TTL_LONG));
            }
            if (!answers.isEmpty()) {
                extra.add(addr(ip, TTL_SHORT));
            }
        } else if (name.equals(hostFqdn.toLowerCase(java.util.Locale.US)) && (type == TYPE_A || type == TYPE_ANY)) {
            answers.add(addr(ip, TTL_SHORT));
        }
    }

    // ------------------------------------------------------------------ records

    static final class Rec {
        final String name;
        final int type;
        final int cls;
        int ttl;
        final byte[] rdata;

        Rec(String name, int type, int cls, int ttl, byte[] rdata) {
            this.name = name;
            this.type = type;
            this.cls = cls;
            this.ttl = ttl;
            this.rdata = rdata;
        }
    }

    private Rec ptr(int ttl) {
        return new Rec(SERVICE, TYPE_PTR, 1, ttl, encodeName(instanceFqdn));
    }

    private Rec srv(int ttl) {
        byte[] host = encodeName(hostFqdn);
        byte[] r = new byte[6 + host.length];
        r[4] = (byte) (apiPort >> 8);
        r[5] = (byte) apiPort;
        System.arraycopy(host, 0, r, 6, host.length);
        return new Rec(instanceFqdn, TYPE_SRV, 1 | FLUSH, ttl, r);
    }

    private Rec txtRec(int ttl) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (Map.Entry<String, String> e : txt.entrySet()) {
            byte[] kv = (e.getKey() + "=" + e.getValue()).getBytes(UTF8);
            int n = Math.min(kv.length, 255);
            o.write(n);
            o.write(kv, 0, n);
        }
        if (o.size() == 0) {
            o.write(0);
        }
        return new Rec(instanceFqdn, TYPE_TXT, 1 | FLUSH, ttl, o.toByteArray());
    }

    private Rec addr(String ip, int ttl) {
        String[] parts = ip.split("\\.");
        byte[] a = new byte[4];
        for (int i = 0; i < 4 && i < parts.length; i++) {
            a[i] = (byte) Integer.parseInt(parts[i]);
        }
        return new Rec(hostFqdn, TYPE_A, 1 | FLUSH, ttl, a);
    }

    static byte[] encodeName(String name) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        String[] labels = name.split("\\.");
        for (int i = 0; i < labels.length; i++) {
            if (labels[i].length() == 0) {
                continue;
            }
            byte[] l = labels[i].getBytes(UTF8);
            int n = Math.min(l.length, 63);
            o.write(n);
            o.write(l, 0, n);
        }
        o.write(0);
        return o.toByteArray();
    }

    /** A DNS response; echoes the question of a legacy (non-multicast) query when one is given. */
    static byte[] build(int id, Query echo, List<Rec> answers, List<Rec> extra) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int qd = echo == null ? 0 : echo.questions.size();
        put16(o, id);
        put16(o, 0x8400); // response, authoritative
        put16(o, qd);
        put16(o, answers.size());
        put16(o, 0);
        put16(o, extra.size());
        if (echo != null) {
            for (int i = 0; i < echo.questions.size(); i++) {
                Question k = echo.questions.get(i);
                byte[] n = encodeName(k.name);
                o.write(n, 0, n.length);
                put16(o, k.type);
                put16(o, k.cls & 0x7fff);
            }
        }
        for (int i = 0; i < answers.size(); i++) {
            write(o, answers.get(i));
        }
        for (int i = 0; i < extra.size(); i++) {
            write(o, extra.get(i));
        }
        return o.toByteArray();
    }

    private static void write(ByteArrayOutputStream o, Rec r) {
        byte[] n = encodeName(r.name);
        o.write(n, 0, n.length);
        put16(o, r.type);
        put16(o, r.cls);
        put16(o, r.ttl >>> 16);
        put16(o, r.ttl & 0xffff);
        put16(o, r.rdata.length);
        o.write(r.rdata, 0, r.rdata.length);
    }

    private static void put16(ByteArrayOutputStream o, int v) {
        o.write((v >> 8) & 0xff);
        o.write(v & 0xff);
    }

    // ------------------------------------------------------------------ parsing

    static final class Question {
        final String name;
        final int type;
        final int cls;

        Question(String name, int type, int cls) {
            this.name = name;
            this.type = type;
            this.cls = cls;
        }
    }

    /** The header and questions of a DNS message. */
    static final class Query {
        int id;
        int flags;
        int answerCount;
        final List<Question> questions = new ArrayList<Question>();

        /** Returns null for a response and throws for a malformed message. */
        static Query parse(byte[] b, int len) {
            if (len < 12) {
                throw new IllegalArgumentException("short message");
            }
            Query q = new Query();
            q.id = u16(b, 0);
            q.flags = u16(b, 2);
            int qd = u16(b, 4);
            q.answerCount = u16(b, 6);
            if ((q.flags & 0x8000) != 0) {
                return null;
            }
            int pos = 12;
            for (int i = 0; i < qd; i++) {
                StringBuilder name = new StringBuilder();
                pos = readName(b, len, pos, name);
                if (pos + 4 > len) {
                    throw new IllegalArgumentException("truncated question");
                }
                int type = u16(b, pos);
                int cls = u16(b, pos + 2);
                pos += 4;
                q.questions.add(new Question(name.toString(), type, cls));
            }
            return q;
        }
    }

    public static int u16(byte[] b, int p) {
        return ((b[p] & 0xff) << 8) | (b[p + 1] & 0xff);
    }

    /** Reads a possibly compressed name starting at pos; returns the position after it. */
    public static int readName(byte[] b, int len, int pos, StringBuilder out) {
        int end = -1;
        int jumps = 0;
        int p = pos;
        while (true) {
            if (p >= len) {
                throw new IllegalArgumentException("name runs past the message");
            }
            int c = b[p] & 0xff;
            if (c == 0) {
                p++;
                break;
            }
            if ((c & 0xC0) == 0xC0) {
                if (p + 1 >= len) {
                    throw new IllegalArgumentException("bad pointer");
                }
                if (end < 0) {
                    end = p + 2;
                }
                p = ((c & 0x3f) << 8) | (b[p + 1] & 0xff);
                if (++jumps > 20) {
                    throw new IllegalArgumentException("pointer loop");
                }
                continue;
            }
            if ((c & 0xC0) != 0 || p + 1 + c > len) {
                throw new IllegalArgumentException("bad label");
            }
            if (out.length() > 0) {
                out.append('.');
            }
            out.append(new String(b, p + 1, c, UTF8));
            p += 1 + c;
        }
        return end >= 0 ? end : p;
    }
}
