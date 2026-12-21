package com.changan.carctl;

import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Method;

/**
 * Headless root CLI to talk to AAOS car_service via raw binder (no vendor android.car classes).
 * Usage:
 *   svc <name>
 *   get <svcName> <propHex> <area>
 *   setint <svcName> <propHex> <area> <value>
 *   setbool <svcName> <propHex> <area> <0|1>
 *   setfloat <svcName> <propHex> <area> <value>
 * Services: hvac, cabin, ...
 */
public final class CarCli {

    private static final String CAR_TOKEN = "android.car.ICar";
    private static final String PROP_TOKEN = "android.car.hardware.property.ICarProperty";
    private static final int TX_GET_CAR_SERVICE = 2;
    private static final int TX_GET_PROPERTY = 4;
    private static final int TX_SET_PROPERTY = 5;

    private CarCli() {}

    public static void main(String[] args) {
        try {
            int rc = run(args);
            System.exit(rc);
        } catch (Throwable t) {
            System.err.println("ERR " + t);
            t.printStackTrace(System.err);
            System.exit(2);
        }
    }

    private static int run(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("usage: svc <name> | get|setint|setbool|setfloat <svcName> <propHex> <area> [value]");
            return 2;
        }
        IBinder car = getService("car_service");
        if (car == null) {
            System.out.println("car_service not found");
            return 3;
        }
        String op = args[0];
        if ("svc".equals(op)) {
            IBinder svc = getCarService(car, args[1]);
            System.out.println(args[1] + " -> " + svc);
            return svc == null ? 4 : 0;
        }
        if (args.length < 4) {
            System.err.println("usage: " + op + " <svcName> <propHex> <area> [value]");
            return 2;
        }
        String svcName = args[1];
        IBinder prop = getCarService(car, svcName);
        if (prop == null) {
            System.out.println(svcName + " service binder null");
            return 4;
        }
        if ("get".equals(op)) {
            int id = parseHex(args[2]);
            int area = Integer.decode(args[3]);
            return doGet(prop, id, area);
        }
        if ("setint".equals(op)) {
            int id = parseHex(args[2]);
            int area = Integer.decode(args[3]);
            int v = Integer.decode(args[4]);
            return doSet(prop, id, area, v);
        }
        if ("setbool".equals(op)) {
            int id = parseHex(args[2]);
            int area = Integer.decode(args[3]);
            boolean v = !"0".equals(args[4]);
            return doSet(prop, id, area, v);
        }
        if ("setfloat".equals(op)) {
            int id = parseHex(args[2]);
            int area = Integer.decode(args[3]);
            float v = Float.parseFloat(args[4]);
            return doSet(prop, id, area, v);
        }
        System.err.println("unknown op " + op);
        return 2;
    }

    private static int parseHex(String s) {
        return (int) Long.parseLong(s.replace("0x", "").replace("0X", ""), 16);
    }

    private static IBinder getService(String name) throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        Method m = sm.getMethod("getService", String.class);
        return (IBinder) m.invoke(null, name);
    }

    private static IBinder getCarService(IBinder car, String name) {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(CAR_TOKEN);
            d.writeString(name);
            if (!car.transact(TX_GET_CAR_SERVICE, d, r, 0)) return null;
            r.readException();
            return r.readStrongBinder();
        } catch (Throwable t) {
            System.err.println("getCarService(" + name + "): " + t);
            return null;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    private static byte[] readBlob(Parcel p) throws Exception {
        Method m = Parcel.class.getMethod("readBlob");
        return (byte[]) m.invoke(p);
    }

    private static int doGet(IBinder prop, int id, int area) {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(PROP_TOKEN);
            d.writeInt(id);
            d.writeInt(area);
            if (!prop.transact(TX_GET_PROPERTY, d, r, 0)) {
                System.out.println("transact failed");
                return 5;
            }
            r.readException();
            int present = r.readInt();
            if (present == 0) {
                System.out.println(String.format("0x%08x area=%d: null", id, area));
                return 0;
            }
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
                val = readBlob(r);
            } else {
                val = r.readValue(CarCli.class.getClassLoader());
            }
            System.out.println(String.format("0x%08x area=%d val=%s status=%d ts=%d (%s)",
                    pid, aid, String.valueOf(val), status, ts, cls));
            return 0;
        } catch (Throwable t) {
            System.out.println("get err: " + t);
            return 5;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    private static int doSet(IBinder prop, int id, int area, Object value) {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(PROP_TOKEN);
            d.writeInt(1); // value present
            d.writeInt(id);
            d.writeInt(area);
            d.writeInt(0); // status OK
            d.writeLong(System.currentTimeMillis() * 1000000L);
            d.writeString(value.getClass().getName());
            d.writeValue(value);
            if (!prop.transact(TX_SET_PROPERTY, d, r, 0)) {
                System.out.println("transact failed");
                return 5;
            }
            r.readException();
            System.out.println(String.format("set 0x%08x area=%d %s -> ok", id, area, value));
            return 0;
        } catch (Throwable t) {
            System.out.println(String.format("set 0x%08x area=%d %s -> err: %s", id, area, value, t));
            return 6;
        } finally {
            r.recycle();
            d.recycle();
        }
    }
}
