package com.changan.voiceassistant;

import android.content.Context;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;

/**
 * Громкость головного устройства Changan S202.
 *
 * <p>На ГУ реальная громкость живёт не в {@code AudioManager.STREAM_MUSIC}, а в
 * вендорском сервисе {@code wt_audio_service}: он хранит индекс усиления для
 * каждой группы и отдаёт его усилителю. {@code android.car} на этой прошивке
 * отвечает пустой реализацией (диапазоны 0..0), поэтому обращаемся к
 * вендорскому binder напрямую — теми же вызовами, что и аппаратные кнопки
 * громкости. Когда сервиса нет (эмулятор, обычный телефон), метод возвращает
 * false, и вызывающий код откатывается на {@link android.media.AudioManager}.
 */
final class CarVolumeController {

    private static final String TAG = "ChanganVoice";

    /** Сервис, публикуемый вендорским аудио-приложением в ServiceManager. */
    private static final String SERVICE_NAME = "wt_audio_service";
    private static final String AUDIO_DESCRIPTOR = "com.wt.media.IAudio";
    private static final String CAR_DESCRIPTOR = "com.wt.media.ICarAudio";

    /** {@code IAudio.getWtAudioService(String)}: возвращает ICarAudio binder. */
    private static final int TX_SUB_SERVICE = 1;

    /** Транзакции {@code com.wt.media.ICarAudio$Stub}. */
    private static final int TX_SET_GROUP_VOLUME = 1;
    private static final int TX_GET_GROUP_MAX = 2;
    private static final int TX_GET_GROUP_MIN = 3;
    private static final int TX_GET_GROUP_VOLUME = 4;
    /** {@code getVolumeGroupIdForUsage}; 0x17 — это force5Point1Output. */
    private static final int TX_GROUP_FOR_USAGE = 31;

    /** {@code AudioAttributes.USAGE_MEDIA}. */
    private static final int USAGE_MEDIA = 1;

    /**
     * {@code AudioManager.FLAG_SHOW_UI} (0x1) плюс бит, который несут
     * аппаратные кнопки на этом ГУ: фреймворк показывает штатный оверлей
     * громкости.
     */
    private static final int VOLUME_FLAGS = 0x1001;

    /** Не дёргаем сервис слишком часто, если он ещё не поднялся после загрузки. */
    private static final long OPEN_RETRY_MS = 1000L;

    private static CarVolumeController sInstance;
    private static long sLastOpen = -OPEN_RETRY_MS;

    private final IBinder mCar;
    private final int mGroupId;

    private CarVolumeController(IBinder car, int groupId) {
        mCar = car;
        mGroupId = groupId;
    }

    /**
     * Меняет громкость медиа-группы на {@code direction} шагов:
     * +1 — громче ({@code AudioManager.ADJUST_RAISE}),
     * -1 — тише ({@code AudioManager.ADJUST_LOWER}).
     *
     * @return true, если команду применил вендорский аудио-сервис
     */
    static boolean step(Context context, int direction) {
        if (direction == 0) return false;
        CarVolumeController volume = get(context);
        if (volume == null) return false;
        return volume.applyStep(direction > 0 ? 1 : -1);
    }

    /** Текущий индекс усиления медиа-группы или -1, если сервис недоступен. */
    static int level(Context context) {
        CarVolumeController volume = get(context);
        if (volume == null) return -1;
        return volume.current();
    }

    private static synchronized CarVolumeController get(Context context) {
        if (sInstance != null) {
            return sInstance;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - sLastOpen < OPEN_RETRY_MS) {
            return null;
        }
        sLastOpen = now;
        sInstance = open();
        return sInstance;
    }

    private static CarVolumeController open() {
        try {
            IBinder audio = audioService();
            if (audio == null) {
                Log.i(TAG, "car volume: no wt_audio_service, using stream volume");
                return null;
            }
            IBinder car = subService(audio);
            if (car == null) {
                Log.i(TAG, "car volume: no car audio binder, using stream volume");
                return null;
            }
            int groupId = call(car, TX_GROUP_FOR_USAGE, USAGE_MEDIA);
            if (groupId < 0) {
                Log.i(TAG, "car volume: no group for media, using stream volume");
                return null;
            }
            CarVolumeController volume = new CarVolumeController(car, groupId);
            Log.i(TAG, "car volume: group " + groupId + " range "
                    + volume.min() + ".." + volume.max()
                    + " now " + volume.current() + " via " + SERVICE_NAME);
            return volume;
        } catch (Throwable error) {
            Log.i(TAG, "car volume unavailable: " + error);
            return null;
        }
    }

    /** {@code ServiceManager.getService("wt_audio_service")}, скрытый API. */
    private static IBinder audioService() throws Exception {
        Object binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class)
                .invoke(null, SERVICE_NAME);
        return binder instanceof IBinder ? (IBinder) binder : null;
    }

    /** {@code IAudio.getWtAudioService} выдаёт ICarAudio binder. */
    private static IBinder subService(IBinder audio) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(AUDIO_DESCRIPTOR);
            data.writeString(SERVICE_NAME);
            if (!audio.transact(TX_SUB_SERVICE, data, reply, 0)) {
                return null;
            }
            reply.readException();
            return reply.readStrongBinder();
        } catch (Throwable error) {
            Log.i(TAG, "car volume sub service failed: " + error);
            return null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static int call(IBinder car, int code, int arg) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(CAR_DESCRIPTOR);
            data.writeInt(arg);
            if (!car.transact(code, data, reply, 0)) {
                return -1;
            }
            reply.readException();
            return reply.readInt();
        } catch (Throwable error) {
            return -1;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private int current() {
        return call(mCar, TX_GET_GROUP_VOLUME, mGroupId);
    }

    private int min() {
        return call(mCar, TX_GET_GROUP_MIN, mGroupId);
    }

    private int max() {
        return call(mCar, TX_GET_GROUP_MAX, mGroupId);
    }

    private boolean applyStep(int direction) {
        int value = current();
        int low = min();
        int high = max();
        if (value < 0 || high <= low) {
            return false;
        }
        int target = Math.max(low, Math.min(high, value + direction));
        if (target == value) {
            return true;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(CAR_DESCRIPTOR);
            data.writeInt(mGroupId);
            data.writeInt(target);
            data.writeInt(VOLUME_FLAGS);
            if (!mCar.transact(TX_SET_GROUP_VOLUME, data, reply, 0)) {
                return false;
            }
            reply.readException();
            Log.i(TAG, "car volume: " + value + " -> " + target + " of " + high);
            return true;
        } catch (Throwable error) {
            Log.i(TAG, "car volume step failed: " + error);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
