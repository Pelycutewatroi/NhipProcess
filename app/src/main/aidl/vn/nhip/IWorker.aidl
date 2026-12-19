package vn.nhip;
import android.os.Bundle;
import vn.nhip.IChange;
interface IWorker {
    void destroy() = 16777114;
    Bundle call(String verb, String pkg, int user, String value) = 1;
    boolean observe(in int[] uids, IChange callback) = 2;
}
