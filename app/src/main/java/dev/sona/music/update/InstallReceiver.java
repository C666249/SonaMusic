package dev.sona.music.update;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.widget.Toast;
public final class InstallReceiver extends BroadcastReceiver{
 public void onReceive(Context c,Intent i){if(!("dev.sona.music.UPDATE_RESULT".equals(i.getAction())))return;int status=i.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE);if(status==PackageInstaller.STATUS_PENDING_USER_ACTION){Intent next=(Intent)i.getParcelableExtra(Intent.EXTRA_INTENT);if(next!=null){next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);c.startActivity(next);}}else if(status!=PackageInstaller.STATUS_SUCCESS)Toast.makeText(c,"安装未完成，可再次检查更新",Toast.LENGTH_LONG).show();}
}
