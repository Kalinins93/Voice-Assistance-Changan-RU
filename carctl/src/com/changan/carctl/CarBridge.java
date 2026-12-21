package com.changan.carctl;

import android.os.IBinder;
import android.os.Parcel;
import java.lang.reflect.Method;

/** Raw binder bridge to AAOS car_service (no android.car compile dependency). */
public final class CarBridge {
    private static final String CAR_TOKEN = "android.car.ICar";
    private static final String PROP_TOKEN = "android.car.hardware.property.ICarProperty";
    private static final int TX_GET_CAR_SERVICE = 2;
    private static final int TX_GET_PROPERTY = 4;
    private static final int TX_SET_PROPERTY = 5;

    private CarBridge() {}

    public static IBinder getService(String name) throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        Method m = sm.getMethod("getService", String.class);
        return (IBinder) m.invoke(null, name);
    }

    public static IBinder getCarService(IBinder car, String name) {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(CAR_TOKEN);
            d.writeString(name);
            if (!car.transact(TX_GET_CAR_SERVICE, d, r, 0)) return null;
            r.readException();
            return r.readStrongBinder();
        } catch (Throwable t) {
            return null;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    public static String getProperty(IBinder prop, int id, int area) {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(PROP_TOKEN);
            d.writeInt(id);
            d.writeInt(area);
            if (!prop.transact(TX_GET_PROPERTY, d, r, 0)) return "ERR transact_failed";
            r.readException();
            int present = r.readInt();
            if (present == 0) return "OK null";
            int pid = r.readInt();
            int aid = r.readInt();
            int status = r.readInt();
            long ts = r.readLong();
            String cls = r.readString();
            Object val;
            if ("java.lang.String".equals(cls)) {
                byte[] b = readBlob(r);
                val = b == null ? null : new String(b, "UTF-8");
            } else if ("[B".equals(cls)) {
                byte[] b = readBlob(r);
                val = b == null ? "null" : ("bytes:" + b.length);
            } else {
                val = r.readValue(CarBridge.class.getClassLoader());
            }
            return "OK " + String.format("0x%08x area=%d val=%s status=%d ts=%d cls=%s",
                    pid, aid, String.valueOf(val), status, ts, cls);
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    public static String setProperty(IBinder prop, int id, int area, Object value) {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(PROP_TOKEN);
            d.writeInt(1); // present
            d.writeInt(id);
            d.writeInt(area);
            d.writeInt(0); // status
            d.writeLong(System.currentTimeMillis() * 1000000L);
            d.writeString(value.getClass().getName());
            d.writeValue(value);
            if (!prop.transact(TX_SET_PROPERTY, d, r, 0)) return "ERR transact_failed";
            r.readException();
            return "OK set 0x" + Integer.toHexString(id) + " area=" + area + " value=" + value;
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    public static int parseHex(String s) {
        String t = s.trim();
        if (t.startsWith("0x") || t.startsWith("0X")) t = t.substring(2);
        return (int) Long.parseLong(t, 16);
    }

    public static int parseInt(String s) {
        String t = s.trim();
        if (t.startsWith("0x") || t.startsWith("0X")) return parseHex(t);
        return Integer.parseInt(t);
    }

    private static byte[] readBlob(Parcel p) throws Exception {
        Method m = Parcel.class.getMethod("readBlob");
        return (byte[]) m.invoke(p);
    }
}
