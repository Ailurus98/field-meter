package app.fieldmeter.tools;

import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.widget.RemoteViews;

public class ToolWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        String pkg = context.getPackageName();
        RemoteViews views = new RemoteViews(pkg, context.getResources().getIdentifier("tools","layout",pkg));
        for (String tool : new String[]{"speed","sound","level"}) {
            Intent intent = new Intent(context, MainActivity.class).putExtra("tool",tool);
            int view = context.getResources().getIdentifier(tool,"id",pkg);
            views.setOnClickPendingIntent(view, PendingIntent.getActivity(context,view,intent,PendingIntent.FLAG_IMMUTABLE));
        }
        manager.updateAppWidget(ids,views);
    }
}
