package de.wortmonster.jbdtrigger;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/** Device smoke check: fresh launch, actual rendered measurements, persistence and editors. */
public class CockpitSmokeTest extends Instrumentation {
    /** Run against real Android app-specific directories and saved absolute path references. */
    private void privateRideMigrationCheck(SharedPreferences prefs)throws Exception {
        android.content.Context context=getTargetContext();
        if((context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP)!=0)
            throw new AssertionError("Unexpected system backup permission");
        if(android.security.NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted())
            throw new AssertionError("Unexpected cleartext network policy");
        File legacy=TripStorage.legacyRoot(context);
        if(legacy==null)throw new AssertionError("Emulator external storage unavailable");
        File old=new File(legacy,"migration-test"),target=TripStorage.folder(context,"migration-test");
        if(!old.isDirectory()&&!old.mkdirs())throw new AssertionError("Legacy directory");
        File csv=new File(old,"test.csv"),gpx=new File(old,"test.gpx"),json=new File(old,"test.json");
        String priorCsv=prefs.getString("last_csv",null),priorGpx=prefs.getString("last_gpx",null);
        try {
            for(File file:new File[]{csv,gpx,json})java.nio.file.Files.write(file.toPath(),file.getName().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            prefs.edit().putString("last_csv",csv.getAbsolutePath()).putString("last_gpx",gpx.getAbsolutePath()).commit();
            java.util.concurrent.CountDownLatch latch=new java.util.concurrent.CountDownLatch(1);
            AtomicReference<String> error=new AtomicReference<>();
            StorageFolders.install(context).run(()->TripStorage.migrate(context,prefs),message->{error.set(message);latch.countDown();});
            if(!latch.await(30,java.util.concurrent.TimeUnit.SECONDS)||error.get()!=null)throw new AssertionError("Migration worker");
            for(File file:new File[]{csv,gpx,json}){
                File actual=new File(target,file.getName());
                if(file.exists()||!actual.isFile()||!new String(java.nio.file.Files.readAllBytes(actual.toPath()),java.nio.charset.StandardCharsets.UTF_8).equals(file.getName()))
                    throw new AssertionError("Ride file not verified and migrated");
                if(!TripStorage.resolve(context,file.getAbsolutePath()).equals(actual))throw new AssertionError("Old path resolution");
            }
            if(!prefs.getString("last_csv","").equals(new File(target,"test.csv").getAbsolutePath())
                    ||!prefs.getString("last_gpx","").equals(new File(target,"test.gpx").getAbsolutePath()))
                throw new AssertionError("Last ride paths");
            androidx.core.content.FileProvider.getUriForFile(context,context.getPackageName()+".files",new File(target,"test.csv"));
        } finally {
            SharedPreferences.Editor restore=prefs.edit();
            if(priorCsv==null)restore.remove("last_csv");else restore.putString("last_csv",priorCsv);
            if(priorGpx==null)restore.remove("last_gpx");else restore.putString("last_gpx",priorGpx);
            restore.commit();
            for(String file:new String[]{"test.csv","test.gpx","test.json"}){new File(old,file).delete();new File(target,file).delete();}
            old.delete();target.delete();
        }
    }

    private boolean guideOnly, altitudeOnly;
    @Override public void onCreate(Bundle arguments) { guideOnly=arguments!=null&&"guide".equals(arguments.getString("mode"));altitudeOnly=arguments!=null&&"altitude".equals(arguments.getString("mode"));super.onCreate(arguments);start(); }
    @Override public void onStart() {
        if(guideOnly){new GuideScreenshots(this).capture();return;}
        Bundle result = new Bundle();
        try {
            SharedPreferences prefs=getTargetContext().getSharedPreferences("settings",0);
            if(altitudeOnly){
                ScooterProfiles.install(prefs);
                AltitudeCheck.run(getTargetContext(),prefs);
                privateRideMigrationCheck(prefs);
                result.putString("stream","Offline altitude conversion, missing heights, GPX/CSV round trips and private ride migration: OK\n");
                finish(Activity.RESULT_OK,result);return;
            }
            prefs.edit().clear().putString("total_km","123.45").commit();
            prefs.edit().putString("app_background","#F7FAFD").putBoolean("background_gradient_enabled",true)
                    .putString("background_gradient_start","#FFFFFF").putString("background_gradient_end","#DCECF5").commit();
            if(CockpitTheme.readableTileText(prefs,0xffffffff,0x00000000)!=android.graphics.Color.BLACK)
                throw new AssertionError("White active values on a light transparent tile must become black");
            if(CockpitTheme.readableTileText(prefs,0xffffffff,0xff0c1720)!=android.graphics.Color.WHITE)
                throw new AssertionError("White values on a dark custom tile must remain white");
            Activity activity=startActivitySync(new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            AltitudeCheck.run(getTargetContext(),prefs);
            privateRideMigrationCheck(prefs);
            connectionDiagnosticsCheck(activity);
            checked(()->systemInsetsCheck(activity));
            checked(()->{
                if(!contains(activity.getWindow().getDecorView(),"ScootPit BMS"))throw new AssertionError("App name");
                if(!contains(activity.getWindow().getDecorView(),"123,45 km"))throw new AssertionError("Saved odometer before readiness");
                if(prefs.contains("device_address")||!contains(activity.getWindow().getDecorView(),"BMS auswählen"))throw new AssertionError("Fresh installation must require BMS selection");
                try{CockpitBoard board=(CockpitBoard)findBoard(activity.getWindow().getDecorView());CockpitBoard.validate(board.tiles);
                    if(board.tiles.length()!=24||!board.tiles.getJSONObject(0).getString("key").equals("consumption_500m")||!board.tiles.getJSONObject(0).getString("background").equals("#00000000"))throw new AssertionError("Screenshot default layout");
                    org.json.JSONArray portrait=CockpitBoard.standardDefaults(activity,"cockpit_board");
                    org.json.JSONArray landscape=CockpitBoard.standardDefaults(activity,"cockpit_board_landscape");
                    CockpitBoard.validate(landscape);
                    if(!board.tiles.toString().equals(portrait.toString())||portrait.length()!=24||landscape.length()!=24)throw new AssertionError("Standardlayout must match the supplied portrait and landscape presets");
                    org.json.JSONArray sourceScales=new org.json.JSONArray(portrait.toString());
                    for(int i=0;i<sourceScales.length();i++){org.json.JSONObject tile=sourceScales.getJSONObject(i);if(tile.getString("key").equals("consumption_500m"))tile.put("scale_max",31).put("scale_gradient_low_full",24).put("scale_gradient_high_full",91).put("scale_gradient_low","#112233");}
                    org.json.JSONArray synced=CockpitBoard.syncScaleSettings(sourceScales,landscape);
                    if(!synced.getJSONObject(0).getString("key").equals(landscape.getJSONObject(0).getString("key"))||synced.getJSONObject(0).getInt("x")!=landscape.getJSONObject(0).getInt("x")||synced.getJSONObject(0).getInt("scale_max")!=31||synced.getJSONObject(0).getInt("scale_gradient_low_full")!=24||synced.getJSONObject(0).getInt("scale_gradient_high_full")!=91||!synced.getJSONObject(0).getString("scale_gradient_low").equals("#112233"))throw new AssertionError("Scale sync must preserve layout and transfer scale settings");
                    org.json.JSONObject landscapeGauge=landscape.getJSONObject(0),landscapePower=landscape.getJSONObject(1),landscapeSoc=landscape.getJSONObject(2);
                    int landscapeBottom=0;for(int i=0;i<landscape.length();i++){org.json.JSONObject tile=landscape.getJSONObject(i);landscapeBottom=Math.max(landscapeBottom,tile.getInt("y")+tile.getInt("h"));}
                    if(landscapeGauge.getInt("x")!=6||landscapeGauge.getInt("y")!=0||landscapeGauge.getInt("w")!=12||landscapeGauge.getInt("h")!=15||landscapePower.getInt("x")!=8||landscapePower.getInt("y")!=7||landscapeSoc.getInt("x")!=11||landscapeSoc.getInt("y")!=7||landscapeBottom!=21)throw new AssertionError("Imported portrait and landscape arrangements");
                    org.json.JSONObject leadGauge=board.tiles.getJSONObject(0),powerGauge=board.tiles.getJSONObject(1),socGauge=board.tiles.getJSONObject(3);
                    if(leadGauge.getInt("w")!=24||leadGauge.getInt("h")!=14||leadGauge.optInt("gauge_sweep")!=240||leadGauge.optInt("display")!=2||powerGauge.optInt("display")!=2||powerGauge.optInt("gauge_sweep")!=160||!socGauge.optBoolean("scale_reverse"))throw new AssertionError("User cockpit gauges");
                    if(socGauge.optInt("scale_gradient_low_full")!=10||socGauge.optInt("scale_gradient_high_full")!=50||board.tiles.getJSONObject(21).optInt("font")!=20||CockpitLayout.tile("free_text").optInt("font")!=20)throw new AssertionError("Imported scale thresholds or 20-sp default");
                    boolean explicitFont28=false;for(int i=0;i<board.tiles.length();i++){org.json.JSONObject tile=board.tiles.getJSONObject(i);if((tile.optString("key").equals("bms_output")||tile.optString("key").equals("outside"))&&tile.optInt("font")==28)explicitFont28=true;}if(!explicitFont28)throw new AssertionError("Explicit font sizes from the settings file were not retained");
                    org.json.JSONArray oldPreset=new org.json.JSONArray(portrait.toString());oldPreset.getJSONObject(3).put("scale_gradient_low_full",20).put("scale_gradient_high_full",80);oldPreset.getJSONObject(21).put("font",28);
                    if(!CockpitBoard.updateImportedDefaults(oldPreset,"cockpit_board",portrait)||oldPreset.getJSONObject(3).optInt("scale_gradient_low_full")!=10||oldPreset.getJSONObject(3).optInt("scale_gradient_high_full")!=50||oldPreset.getJSONObject(21).optInt("font")!=20)throw new AssertionError("Unchanged stock settings were not updated");
                    org.json.JSONArray personalPreset=new org.json.JSONArray(oldPreset.toString());personalPreset.getJSONObject(3).put("scale_gradient_low_full",17).put("scale_gradient_high_full",63);personalPreset.getJSONObject(21).put("font",31);
                    if(CockpitBoard.updateImportedDefaults(personalPreset,"cockpit_board",portrait)||personalPreset.getJSONObject(3).optInt("scale_gradient_low_full")!=17||personalPreset.getJSONObject(21).optInt("font")!=31)throw new AssertionError("Personal scale and font settings were overwritten");
                    if(!prefs.getBoolean("background_gradient_enabled",false)||!prefs.getString("accent_color","").equals("#FF981F")||!prefs.getString("background_gradient_start","").equals("#14232D")||!prefs.getString("background_gradient_end","").equals("#071018"))throw new AssertionError("User cockpit color defaults");
                    if(board.tiles.getJSONObject(2).getDouble("scale_max")!=22)throw new AssertionError("22 km/h default gauge scale");
                    org.json.JSONObject legacyGauge=new org.json.JSONObject().put("key","speed");
                    MetricTile probe=new MetricTile(activity,legacyGauge,0xffffffff,0xffffb300,0xff222222,0);
                    Method progress=MetricTile.class.getDeclaredMethod("progress",String.class);progress.setAccessible(true);
                    if(Math.abs((Double)progress.invoke(probe,"11 km/h")-.5)>.001)throw new AssertionError("Legacy gauge fallback is not 22 km/h");
                    legacyGauge.put("scale_max",40);
                    if(Math.abs((Double)progress.invoke(probe,"11 km/h")-.275)>.001)throw new AssertionError("Custom gauge scale overwritten");
                    org.json.JSONArray previous=CockpitBoard.defaults();
                    for(int i=0;i<previous.length();i++)if(previous.getJSONObject(i).getString("key").equals("image"))previous.getJSONObject(i).put("image_data","test-preserved-marker");
                    previous.put(CockpitLayout.tile("free_text").put("free_text","Meine Notiz").put("x",0).put("y",0).put("w",12).put("h",2));
                    org.json.JSONArray migrated=CockpitBoard.arrange121(previous);boolean imageKept=false,textKept=false;
                    for(int i=0;i<migrated.length();i++){org.json.JSONObject t=migrated.getJSONObject(i);if(t.getString("key").equals("image"))imageKept="test-preserved-marker".equals(t.optString("image_data"));if(t.getString("key").equals("free_text"))textKept="Meine Notiz".equals(t.optString("free_text"));}
                    if(!imageKept||!textKept)throw new AssertionError("Migration lost photo or additional text");
                    org.json.JSONArray full=new org.json.JSONArray();for(int i=0;i<100;i++)full.put(CockpitBoard.position(CockpitLayout.tile("free_text").put("free_text","Notiz "+i),0,i*2,12,2));
                    if(!CockpitBoard.arrange111(full).toString().equals(full.toString()))throw new AssertionError("Full custom board must remain intact when migration cannot fit");
                    CockpitBoard.validate(board.tiles);
                    if(!contains(activity.getWindow().getDecorView(),"Bereit"))throw new AssertionError("Default readiness labels");
                }catch(Exception e){throw new RuntimeException(e);}
                invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{new Intent()
                    .putExtra("soc",75).putExtra("bms_at",System.currentTimeMillis()).putExtra("bms_connected",true)
                    .putExtra("discharge_enabled",true).putExtra("range_km",24.5).putExtra("speed_kmh",18.2).putExtra("temperatures",new double[]{25,30}).putExtra("max_power_w",980.0)});
                View output=findDescription(activity.getWindow().getDecorView(),"BMS-Lastausgang");if(output==null||output.isEnabled())throw new AssertionError("No enabled BMS control without readiness");
                if(!contains(activity.getWindow().getDecorView(),"25,0 °C")||!contains(activity.getWindow().getDecorView(),"30,0 °C"))throw new AssertionError("Independent temperatures");
                if(!contains(activity.getWindow().getDecorView(),"980 W"))throw new AssertionError("Maximum power");
                if(!contains(activity.getWindow().getDecorView(),"75 %"))throw new AssertionError("SOC");
                if(!contains(activity.getWindow().getDecorView(),"24,5 km"))throw new AssertionError("Range");
            });
            checked(()->{invoke(activity,"startMonitoring",new Class[0],new Object[0]);if(BmsMonitorService.running)throw new AssertionError("Readiness started without BMS");});
            checked(()->{try{java.lang.reflect.Field field=MainActivity.class.getDeclaredField("picker");field.setAccessible(true);BmsPicker picker=(BmsPicker)field.get(activity);for(int i=0;i<20;i++)picker.add(String.format(java.util.Locale.US,"02:00:00:00:01:%02X",i),"JBD-Test "+i,-50-i,true);picker.list.setSelection(19);}catch(Exception e){throw new RuntimeException(e);}});
            checked(()->{try{java.lang.reflect.Field field=MainActivity.class.getDeclaredField("picker");field.setAccessible(true);BmsPicker picker=(BmsPicker)field.get(activity);if(picker.list.getAdapter().getCount()!=20||picker.list.getLastVisiblePosition()<19)throw new AssertionError("BMS picker cannot scroll past three candidates");}catch(Exception e){throw new RuntimeException(e);}});
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);waitForIdleSync();
            checked(()->{
                java.util.concurrent.atomic.AtomicInteger selected=new java.util.concurrent.atomic.AtomicInteger();
                BmsPicker probe=new BmsPicker(activity,(address,name)->{if(!address.equals("02:00:00:00:00:01"))throw new AssertionError("Probe identity");selected.incrementAndGet();});
                try{java.lang.reflect.Field busy=BmsPicker.class.getDeclaredField("busy"),candidate=BmsPicker.class.getDeclaredField("checking");busy.setAccessible(true);candidate.setAccessible(true);busy.set(probe,true);candidate.set(probe,new BmsPicker.Candidate("02:00:00:00:00:01","Test-BMS",-50,true));
                    byte[] frame=new byte[30];frame[0]=(byte)0xdd;frame[1]=3;frame[3]=23;frame[4]=0x13;frame[5]=(byte)0xbf;frame[23]=75;frame[25]=13;frame[29]=0x77;int sum=0;for(int i=2;i<27;i++)sum+=frame[i]&255;int checksum=(-sum)&65535;frame[27]=(byte)(checksum>>8);frame[28]=(byte)checksum;
                    byte[] corrupt=frame.clone();corrupt[5]++;invoke(probe,"receive",new Class[]{byte[].class},new Object[]{corrupt});
                    invoke(probe,"receive",new Class[]{byte[].class},new Object[]{java.util.Arrays.copyOfRange(frame,0,20)});if(selected.get()!=0)throw new AssertionError("Partial/corrupt BMS selected");
                    invoke(probe,"receive",new Class[]{byte[].class},new Object[]{java.util.Arrays.copyOfRange(frame,20,30)});if(selected.get()!=1)throw new AssertionError("Fragmented BMS response not selected");
                }catch(Exception e){throw new RuntimeException(e);}finally{probe.close();}
            });
            checked(()->{
                invoke(activity,"selectBms",new Class[]{String.class,String.class},new Object[]{"02:00:00:00:00:01","Test-BMS"});
                if(!prefs.getString("device_address","").equals("02:00:00:00:00:01")||contains(activity.getWindow().getDecorView(),"BMS auswählen"))throw new AssertionError("Selected BMS not applied");
            });
            customizationCheck(activity,prefs);
            batterySettingsCheck(activity);
            checked(()->unitFontRenderCheck(activity));
            checked(()->{
                try{CockpitBoard board=(CockpitBoard)findBoard(activity.getWindow().getDecorView());for(int i=0;i<board.tiles.length();i++){org.json.JSONObject t=board.tiles.getJSONObject(i);if(t.getString("key").equals("soc"))t.put("h",2);if(t.getString("key").equals("ready_start"))t.put("caption","Los geht’s");}prefs.edit().putString("header_name","Mein Joyor").apply();invoke(activity,"rebuild",new Class[0],new Object[0]);if(!contains(activity.getWindow().getDecorView(),"ScootPit BMS")||!contains(activity.getWindow().getDecorView(),"Los geht’s"))throw new AssertionError("Custom header/button labels");
                org.json.JSONArray rides=new org.json.JSONArray();for(int i=0;i<3;i++)rides.put(new org.json.JSONObject().put("temperature",10+i).put("km",5).put("wh",100));TemperatureHistory.validate(rides);if(Math.abs(TemperatureHistory.estimate(rides,11,15)-20)>.01)throw new AssertionError("Temperature start estimate");if(TemperatureHistory.estimate(rides,30,15)!=15)throw new AssertionError("No unsupported extrapolation");
                CockpitBoard b=(CockpitBoard)findBoard(activity.getWindow().getDecorView());org.json.JSONObject top=b.tiles.getJSONObject(0);top.put("h",8);b.push(top);CockpitBoard.validate(b.tiles);if(b.tiles.getJSONObject(4).getInt("y")<8)throw new AssertionError("Automatic displacement");org.json.JSONObject upper=b.tiles.getJSONObject(1);upper.put("x",top.getInt("x")).put("y",top.getInt("y")).put("allow_overlap",true);top.put("allow_overlap",true);int[][] before=new int[b.tiles.length()][4];for(int i=0;i<before.length;i++){org.json.JSONObject item=b.tiles.getJSONObject(i);before[i]=new int[]{item.getInt("x"),item.getInt("y"),item.getInt("w"),item.getInt("h")};}b.push(b.tiles.getJSONObject(2));for(int i=0;i<before.length;i++){org.json.JSONObject item=b.tiles.getJSONObject(i);if(item.getInt("x")!=before[i][0]||item.getInt("y")!=before[i][1]||item.getInt("w")!=before[i][2]||item.getInt("h")!=before[i][3])throw new AssertionError("Selecting another tile changed layered layout");}CockpitBoard.validate(b.tiles);top.put("h",6);b.compact();
                }catch(Exception e){throw new RuntimeException(e);}
            });
            profileCheck(prefs);
            officialVersionCheck(activity,prefs);
            designCheck(activity,prefs);
            averageCheck(activity,prefs);
            checked(()->{
                boolean old=BmsMonitorService.running;
                try{invoke(activity,"addTile",new Class[]{String.class},new Object[]{"bms_cell_delta"});
                    TextView heading=findText(activity.getWindow().getDecorView(),"ScootPit BMS");if(heading==null||heading.getCurrentTextColor()!=android.graphics.Color.parseColor("#42A5F5"))throw new AssertionError("Independent header colour");
                    BmsMonitorService.running=true;long now=System.currentTimeMillis();Intent status=new Intent().putExtra("bms_connected",true).putExtra("bms_at",now).putExtra("bms_values","{\"bms_cell_delta\":\"5 mV\"}").putExtra("bms_times","{\"bms_cell_delta\":"+now+"}");
                    invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{status});MetricTile tile=findMetric(activity.getWindow().getDecorView(),"bms_cell_delta");
                    if(!tile.getText().toString().equals("5 mV")||tile.getContentDescription().toString().contains("nicht aktuell"))throw new AssertionError("Optional BMS tile value/freshness");
                    status.putExtra("bms_times","{\"bms_cell_delta\":"+(now-16000)+"}");invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{status});if(!tile.getContentDescription().toString().contains("nicht aktuell"))throw new AssertionError("Stale optional tile");
                }finally{BmsMonitorService.running=old;}
            });
            storageCheck(prefs);
            checked(()->{
                boolean running=BmsMonitorService.running;
                String savedBoard=((org.json.JSONArray)member(activity,"boardTiles")).toString();
                try{
                    org.json.JSONArray customBoard=new org.json.JSONArray(savedBoard);boolean customSoc=false;
                    for(int i=0;i<customBoard.length();i++)if(customBoard.getJSONObject(i).optString("key").equals("soc")){customBoard.getJSONObject(i).put("background","#64B966");customSoc=true;break;}
                    if(!customSoc)throw new AssertionError("SOC tile for custom background check");
                    setMember(activity,"boardTiles",customBoard);prefs.edit().putString("cockpit_board",customBoard.toString()).putString("tile_background","#64B966").apply();invoke(activity,"rebuild",new Class[0],new Object[0]);
                    BmsMonitorService.running=true;
                    Intent fresh=new Intent().putExtra("soc",75).putExtra("range_km",24.5).putExtra("bms_at",System.currentTimeMillis()).putExtra("bms_connected",true).putExtra("trip_active",true).putExtra("gps_at",System.currentTimeMillis()).putExtra("outside_temperature",15.0).putExtra("weather_at",System.currentTimeMillis());
                    invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{fresh});
                    MetricTile soc=findMetric(activity.getWindow().getDecorView(),"soc"),power=findMetric(activity.getWindow().getDecorView(),"power");
                    if(soc.getContentDescription().toString().contains("nicht aktuell")||power.getContentDescription().toString().contains("nicht aktuell"))throw new AssertionError("Fresh zero is active");
                    if(tileBackground(soc)!=android.graphics.Color.parseColor("#64B966"))throw new AssertionError("Fresh custom background");
                    Intent stale=new Intent(fresh).putExtra("bms_at",System.currentTimeMillis()-9000).putExtra("gps_at",System.currentTimeMillis()-9000).putExtra("weather_at",System.currentTimeMillis()-1801000);
                    invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{stale});
                    if(!soc.getText().toString().equals("75 %")||!soc.getContentDescription().toString().contains("nicht aktuell"))throw new AssertionError("Stale reading retained and marked");
                    int bg=tileBackground(soc);if(android.graphics.Color.red(bg)!=android.graphics.Color.green(bg)||android.graphics.Color.green(bg)!=android.graphics.Color.blue(bg))throw new AssertionError("Inactive custom background remains coloured");
                    MetricTile staleGauge=findMetric(activity.getWindow().getDecorView(),"speed");staleGauge.layout(0,0,320,160);Bitmap pixels=Bitmap.createBitmap(320,160,Bitmap.Config.ARGB_8888);staleGauge.draw(new android.graphics.Canvas(pixels));
                    for(int y=0;y<pixels.getHeight();y++)for(int x=0;x<pixels.getWidth();x++){int p=pixels.getPixel(x,y);if(android.graphics.Color.alpha(p)>0&&(android.graphics.Color.red(p)!=android.graphics.Color.green(p)||android.graphics.Color.green(p)!=android.graphics.Color.blue(p)))throw new AssertionError("Inactive text/bar remains coloured");}pixels.recycle();
                    if(!findMetric(activity.getWindow().getDecorView(),"speed").getContentDescription().toString().contains("nicht aktuell")||!findMetric(activity.getWindow().getDecorView(),"outside").getContentDescription().toString().contains("nicht aktuell"))throw new AssertionError("GPS/weather freshness");
                    invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{fresh});if(tileBackground(soc)!=android.graphics.Color.parseColor("#64B966")||soc.getContentDescription().toString().contains("nicht aktuell"))throw new AssertionError("Fresh colour restoration");
                    BmsMonitorService.running=false;invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{fresh});
                    if(!soc.getContentDescription().toString().contains("nicht aktuell")||!findMetric(activity.getWindow().getDecorView(),"distance").getContentDescription().toString().contains("nicht aktuell")||findMetric(activity.getWindow().getDecorView(),"total").getContentDescription().toString().contains("nicht aktuell"))throw new AssertionError("Stopped tracking and odometer");
                    invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{new Intent()});if(!soc.getContentDescription().toString().contains("nicht aktuell"))throw new AssertionError("Missing value");
                }catch(Exception e){throw new RuntimeException(e);}finally{
                    BmsMonitorService.running=running;
                    try{setMember(activity,"boardTiles",new org.json.JSONArray(savedBoard));}catch(Exception e){throw new RuntimeException(e);}
                    prefs.edit().putString("cockpit_board",savedBoard).remove("tile_background").apply();invoke(activity,"rebuild",new Class[0],new Object[0]);
                }
            });
            checked(()->invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{new Intent().putExtra("soc",75).putExtra("range_km",24.5).putExtra("speed_kmh",18.2).putExtra("bms_at",System.currentTimeMillis()).putExtra("bms_connected",true).putExtra("temperatures",new double[]{25,30}).putExtra("max_power_w",980.0)}));
            screenshot("cockpit.png");
            checked(()->invoke(activity,"editLayout",new Class[0],new Object[0]));
            screenshot("layout-editor.png");
            checked(()->{
                try{java.lang.reflect.Field tiles=MainActivity.class.getDeclaredField("boardTiles");tiles.setAccessible(true);org.json.JSONArray layout=(org.json.JSONArray)tiles.get(activity);CockpitBoard.validate(layout);CockpitBoard board=(CockpitBoard)findBoard(activity.getWindow().getDecorView());layout.getJSONObject(1).put("x",0).put("y",board.bottom()).put("w",6).put("h",2);board.requestLayout();}catch(Exception e){throw new RuntimeException(e);}
            });
            checked(()->{
                try{
                    CockpitBoard board=(CockpitBoard)findBoard(activity.getWindow().getDecorView());View overlay=board.getChildAt(3);
                    float x=overlay.getWidth()-4,y=overlay.getHeight()-4;long time=android.os.SystemClock.uptimeMillis();
                    android.view.MotionEvent down=android.view.MotionEvent.obtain(time,time,0,x,y,0);overlay.dispatchTouchEvent(down);down.recycle();
                    android.view.MotionEvent move=android.view.MotionEvent.obtain(time,time+20,2,x+board.getWidth()/24f,y+20*getTargetContext().getResources().getDisplayMetrics().density,0);overlay.dispatchTouchEvent(move);move.recycle();
                    android.view.MotionEvent up=android.view.MotionEvent.obtain(time,time+40,1,x+board.getWidth()/24f,y+20*getTargetContext().getResources().getDisplayMetrics().density,0);overlay.dispatchTouchEvent(up);up.recycle();
                    if(board.tiles.getJSONObject(1).getInt("w")!=7 || board.tiles.getJSONObject(1).getInt("h")!=3)throw new AssertionError("Visual tile resize");
                    if(!clickText(activity.getWindow().getDecorView(),"Speichern"))throw new AssertionError("Editor save");CockpitBoard.validate(new org.json.JSONArray(prefs.getString("cockpit_board","")));
                    org.json.JSONObject snapshot=StorageFolders.install(getTargetContext()).snapshot();if(!snapshot.getJSONObject("settings").getString("total_km").equals("123.45"))throw new AssertionError("Settings snapshot");
                }catch(Exception e){throw new RuntimeException(e);}
            });
            checked(()->{
                try{java.lang.reflect.Field field=MainActivity.class.getDeclaredField("log");field.setAccessible(true);java.util.ArrayDeque<String> log=(java.util.ArrayDeque<String>)field.get(activity);for(int i=0;i<60;i++)log.add("Logeintrag "+i+" – Test der Scrollbarkeit");invoke(activity,"rebuild",new Class[0],new Object[0]);if(!clickText(activity.getWindow().getDecorView(),"Statusdetails / Log ▸"))throw new AssertionError("Log toggle");}catch(Exception e){throw new RuntimeException(e);}
            });
            Thread.sleep(200);
            checked(()->{androidx.core.widget.NestedScrollView log=findLog(activity.getWindow().getDecorView());if(log==null)throw new AssertionError("Log scroll container");log.scrollTo(0,500);if(log.getScrollY()<=0)throw new AssertionError("Log scrolling");});
            checked(()->{
                try{
                    String portrait=prefs.getString("cockpit_board","");
                    org.json.JSONArray landscape=CockpitBoard.load(prefs,"cockpit_board_landscape");
                    if(landscape.length()!=24||landscape.getJSONObject(0).getInt("h")!=15)throw new AssertionError("User landscape default");
                    landscape=new org.json.JSONArray(landscape.toString());landscape.getJSONObject(0).put("caption","Querformat-Test");
                    prefs.edit().putString("cockpit_board_landscape",landscape.toString()).putString("connect_rssi","-85").putString("departure_rssi","-95").commit();
                    if(!CockpitBoard.load(prefs,"cockpit_board_landscape").getJSONObject(0).getString("caption").equals("Querformat-Test"))throw new AssertionError("Independent landscape");
                    if(!CockpitBoard.load(prefs).toString().equals(portrait))throw new AssertionError("Landscape overwrote portrait");
                    StorageFolders.validateValues(StorageFolders.install(getTargetContext()).snapshot().getJSONObject("settings"),false);
                    invoke(activity,"editLayout",new Class[0],new Object[0]);invoke(activity,"editBoardTile",new Class[]{int.class},new Object[]{1});
                    java.lang.reflect.Field dialogField=MainActivity.class.getDeclaredField("tileDialog");dialogField.setAccessible(true);android.app.AlertDialog dialog=(android.app.AlertDialog)dialogField.get(activity);
                    View apply=findText(dialog.getWindow().getDecorView(),"Übernehmen"),back=findText(dialog.getWindow().getDecorView(),"Zurück"),remove=findText(dialog.getWindow().getDecorView(),"Entfernen");
                    if(apply==null||back==null||remove==null||apply.getParent()!=back.getParent()||apply.getParent()!=remove.getParent())throw new AssertionError("Dialog actions not in one row");
                    org.json.JSONObject tile=((CockpitBoard)findBoard(activity.getWindow().getDecorView())).tiles.getJSONObject(1);
                    java.util.ArrayList<android.widget.SeekBar> sliders=new java.util.ArrayList<>();findSliders(dialog.getWindow().getDecorView(),sliders);
                    if(sliders.size()<2)throw new AssertionError("Opacity controls");sliders.get(sliders.size()-2).setProgress(50);sliders.get(sliders.size()-1).setProgress(25);apply.performClick();
                    if(android.graphics.Color.alpha(android.graphics.Color.parseColor(tile.getString("background")))!=128)throw new AssertionError("Tile background alpha");
                    if(android.graphics.Color.alpha(android.graphics.Color.parseColor(tile.getString("text")))!=191)throw new AssertionError("Tile text alpha");
                    clickText(activity.getWindow().getDecorView(),"Zurück");
                }catch(Exception e){throw new RuntimeException(e);}
            });
            String saved=prefs.getString("cockpit_board","");
            checked(()->invoke(activity,"editLayout",new Class[0],new Object[0]));
            final float[] origin=new float[2];
            checked(()->{CockpitBoard board=(CockpitBoard)findBoard(activity.getWindow().getDecorView());View overlay=board.getChildAt(3);origin[0]=overlay.getWidth()/2f;origin[1]=overlay.getHeight()/2f;long t=android.os.SystemClock.uptimeMillis();android.view.MotionEvent down=android.view.MotionEvent.obtain(t,t,0,origin[0],origin[1],0);overlay.dispatchTouchEvent(down);down.recycle();});
            Thread.sleep(450);
            checked(()->{try{CockpitBoard board=(CockpitBoard)findBoard(activity.getWindow().getDecorView());View overlay=board.getChildAt(3);int y=board.tiles.getJSONObject(1).getInt("y");long t=android.os.SystemClock.uptimeMillis();float x=origin[0]+board.getWidth()/24f,yy=origin[1]+20*getTargetContext().getResources().getDisplayMetrics().density;android.view.MotionEvent move=android.view.MotionEvent.obtain(t,t,2,x,yy,0);overlay.dispatchTouchEvent(move);move.recycle();android.view.MotionEvent up=android.view.MotionEvent.obtain(t,t+20,1,x,yy,0);overlay.dispatchTouchEvent(up);up.recycle();if(board.tiles.getJSONObject(1).getInt("x")!=1||board.tiles.getJSONObject(1).getInt("y")!=y+1)throw new AssertionError("Visual tile drag");if(!clickText(activity.getWindow().getDecorView(),"Zurück"))throw new AssertionError("Editor cancel");if(!prefs.getString("cockpit_board","").equals(saved))throw new AssertionError("Cancel changed saved layout");CockpitBoard restored=(CockpitBoard)findBoard(activity.getWindow().getDecorView());if(restored.tiles.getJSONObject(1).getInt("x")!=0)throw new AssertionError("Cancel did not restore layout");}catch(Exception e){throw new RuntimeException(e);}});
            checked(()->invoke(activity,"startMonitoring",new Class[0],new Object[0]));
            Thread.sleep(1200);
            if(!BmsMonitorService.running || BmsMonitorService.latestStatus==null)throw new AssertionError("Readiness service");
            coastingAndStopCheck(prefs);
            dischargeFeedbackCheck(activity);
            long stamp=BmsMonitorService.latestStatus.getLongExtra("timestamp",0);
            getUiAutomation().executeShellCommand("input keyevent 223").close();
            Thread.sleep(6200);
            android.os.PowerManager power=getTargetContext().getSystemService(android.os.PowerManager.class);
            if(power.isInteractive())throw new AssertionError("Screen should be off");
            if(BmsMonitorService.latestStatus.getLongExtra("timestamp",0)<=stamp)throw new AssertionError("Screen-off readiness heartbeat");
            getUiAutomation().executeShellCommand("input keyevent 224").close();
            getUiAutomation().executeShellCommand("wm dismiss-keyguard").close();
            Thread.sleep(500);
            checked(()->activity.startActivity(new Intent(activity,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)));
            if(!BmsMonitorService.running)throw new AssertionError("Cockpit reopening stops readiness");
            checked(()->invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{new Intent()
                .putExtra("bms_connected",true).putExtra("bms_at",System.currentTimeMillis()).putExtra("discharge_enabled",true)}));
            screenshot("cockpit-controls.png");
            checked(()->activity.stopService(new Intent(activity,BmsMonitorService.class)));
            Thread.sleep(300);
            if(BmsMonitorService.running)throw new AssertionError("Readiness stop");
            checked(()->{invoke(activity,"editLayout",new Class[0],new Object[0]);try{((CockpitBoard)findBoard(activity.getWindow().getDecorView())).tiles.getJSONObject(0).put("caption","Portrait draft");}catch(Exception e){throw new RuntimeException(e);}});
            android.app.Instrumentation.ActivityMonitor landscapeMonitor=addMonitor(MainActivity.class.getName(),null,false);
            checked(()->activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            Activity landscape=landscapeMonitor.waitForActivityWithTimeout(10000);if(landscape==null)throw new AssertionError("Landscape recreation");waitForIdleSync();removeMonitor(landscapeMonitor);checked(()->systemInsetsCheck(landscape));
            checked(()->{if(landscape.getResources().getConfiguration().orientation!=android.content.res.Configuration.ORIENTATION_LANDSCAPE)throw new AssertionError("Landscape activity orientation");View header=findTag(landscape.getWindow().getDecorView(),"cockpit_header"),readiness=findTag(landscape.getWindow().getDecorView(),"cockpit_readiness_status");CockpitBoard compactBoard=(CockpitBoard)findBoard(landscape.getWindow().getDecorView());if(header==null||readiness==null||readiness.getParent()!=header)throw new AssertionError("Landscape readiness belongs in the header");if(header.getHeight()>Math.round(64*landscape.getResources().getDisplayMetrics().density))throw new AssertionError("Landscape header was not compacted");int expectedBoardHeight=Math.round(CockpitBoard.GRID_UNIT_DP*landscape.getResources().getDisplayMetrics().density)*(compactBoard.bottom()+4);if(compactBoard.getMeasuredHeight()!=expectedBoardHeight)throw new AssertionError("Landscape grid must keep the original 20-dp units (expected "+expectedBoardHeight+", got "+compactBoard.getMeasuredHeight()+")");if(!contains(landscape.getWindow().getDecorView(),"Layout: Querformat · Kachel lange drücken und ziehen · unten rechts Größe ziehen · antippen für Inhalt/Farbe."))throw new AssertionError("Landscape editor lost");try{compactBoard.tiles.getJSONObject(0).put("caption","Landscape draft");}catch(Exception e){throw new RuntimeException(e);}});
            checked(()->{try{invoke(landscape,"storageSettings",new Class[0],new Object[0]);}catch(Exception e){throw new RuntimeException(e);}});
            waitForIdleSync();
            checked(()->{try{java.lang.reflect.Field field=MainActivity.class.getDeclaredField("storageDialog");field.setAccessible(true);android.app.AlertDialog dialog=(android.app.AlertDialog)field.get(landscape);View scroll=findTag(dialog.getWindow().getDecorView(),"submenu_scroll");if(!(scroll instanceof android.widget.ScrollView)||!scroll.isVerticalScrollBarEnabled())throw new AssertionError("Landscape storage submenu must use a scrollable container");dialog.dismiss();}catch(Exception e){throw new RuntimeException(e);}});
            android.app.Instrumentation.ActivityMonitor portraitMonitor=addMonitor(MainActivity.class.getName(),null,false);
            checked(()->landscape.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
            Activity portrait=portraitMonitor.waitForActivityWithTimeout(10000);if(portrait==null)throw new AssertionError("Portrait recreation");waitForIdleSync();removeMonitor(portraitMonitor);checked(()->systemInsetsCheck(portrait));
            checked(()->{if(portrait.getResources().getConfiguration().orientation!=android.content.res.Configuration.ORIENTATION_PORTRAIT)throw new AssertionError("Portrait activity orientation");View header=findTag(portrait.getWindow().getDecorView(),"cockpit_header"),readiness=findTag(portrait.getWindow().getDecorView(),"cockpit_readiness_status");if(readiness==null||readiness.getParent()==header)throw new AssertionError("Portrait readiness should remain below the header");});
            checked(()->{try{if(!((CockpitBoard)findBoard(portrait.getWindow().getDecorView())).tiles.getJSONObject(0).getString("caption").equals("Portrait draft"))throw new AssertionError("Portrait draft lost on rotation");if(!clickText(portrait.getWindow().getDecorView(),"Speichern"))throw new AssertionError("Save orientation drafts");if(!new org.json.JSONArray(prefs.getString("cockpit_board_landscape","")).getJSONObject(0).getString("caption").equals("Landscape draft"))throw new AssertionError("Landscape draft lost on save");}catch(Exception e){throw new RuntimeException(e);}});
            statusBarLaunchCheck(portrait,prefs);
            result.putString("stream","Cockpit launch, status-bar contrast, battery/range display, persisted odometer layout editor and screen-off readiness: OK\n");
            finish(Activity.RESULT_OK,result);
        } catch(Throwable e){try{screenshot("failure.png");}catch(Exception ignored){}result.putString("stream", "FAIL: "+android.util.Log.getStackTraceString(e));finish(Activity.RESULT_CANCELED,result);}
    }
    private void customizationCheck(Activity activity,SharedPreferences prefs)throws Throwable{
        getUiAutomation();
        checked(()->{
            TextView profile=findText(activity.getWindow().getDecorView(),"Mein Scooter");
            if(profile==null || (profile.getTransformationMethod()!=null&&profile.getTransformationMethod().getClass().getSimpleName().contains("AllCaps")))throw new AssertionError("Profile label forced to uppercase");
            invoke(activity,"showSettings",new Class[0],new Object[0]);
        });
        checked(()->{
            android.app.AlertDialog menu=(android.app.AlertDialog)member(activity,"settingsDialog");
            menu.getListView().performItemClick(menu.getListView().getChildAt(4),4,4);
            if(!menu.isShowing())throw new AssertionError("Settings parent was dismissed");
        });
        waitForIdleSync();
        checked(()->{android.app.AlertDialog battery=(android.app.AlertDialog)member(activity,"batteryConfigDialog");
            if(!battery.isShowing()||!inputAfterLabel(battery.getWindow().getDecorView(),"Startwert Verbrauch (Wh/km)").getText().toString().equals("20"))throw new AssertionError("20 Wh/km battery default");});
        waitForDialogFocus(activity,"batteryConfigDialog");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);waitForIdleSync();
        android.view.accessibility.AccessibilityNodeInfo returned=null;
        for(int attempt=0;attempt<20;attempt++){returned=getUiAutomation().getRootInActiveWindow();if(returned!=null&&!returned.findAccessibilityNodeInfosByText("App-Farben").isEmpty())break;android.os.SystemClock.sleep(100);}
        if(returned==null||returned.findAccessibilityNodeInfosByText("App-Farben").isEmpty())throw new AssertionError("Settings menu not in foreground after back");
        checked(()->{
            android.app.AlertDialog menu=(android.app.AlertDialog)member(activity,"settingsDialog");
            if(!menu.isShowing())throw new AssertionError("Back did not return to settings");menu.dismiss();
            invoke(activity,"editLayout",new Class[0],new Object[0]);
            invoke(activity,"editBoardTile",new Class[]{int.class},new Object[]{2});
            android.app.AlertDialog dialog=(android.app.AlertDialog)member(activity,"tileDialog");
            if(Double.parseDouble(inputAfterLabel(dialog.getWindow().getDecorView(),"Skalenmaximum (Balken / Rundinstrument)").getText().toString())!=22)throw new AssertionError("Gauge editor default scale");
            android.widget.EditText unitSize=inputAfterLabel(dialog.getWindow().getDecorView(),"Einheit: Schriftgröße (8–80, leer = wie Wert)");
            if(!unitSize.getText().toString().equals("18"))throw new AssertionError("Default gauge unit size");
            unitSize.setText("7");clickText(dialog.getWindow().getDecorView(),"Übernehmen");
            if(!dialog.isShowing())throw new AssertionError("Invalid unit font accepted");unitSize.setText("16");
            spinnerAfterLabel(dialog.getWindow().getDecorView(),"Einheit: Position").setSelection(2);
            spinnerAfterLabel(dialog.getWindow().getDecorView(),"Farbverlauf für Balken und Rundinstrument").setSelection(2);
            inputAfterLabel(dialog.getWindow().getDecorView(),"Endfarbe am Skalenende / hoher Wert (#RRGGBB)").setText("#00FF00");
            inputAfterLabel(dialog.getWindow().getDecorView(),"Mittelfarbe (#RRGGBB)").setText("#FF8000");
            inputAfterLabel(dialog.getWindow().getDecorView(),"Startfarbe am Skalenanfang / niedriger Wert (#RRGGBB)").setText("#FF0000");
            inputAfterLabel(dialog.getWindow().getDecorView(),"Instrument / Balken: Farbe (#RRGGBB)").setText("#26C6DA");
            inputAfterLabel(dialog.getWindow().getDecorView(),"Skala / Hintergrundbogen: Farbe (#RRGGBB)").setText("#AB47BC");
            clickText(dialog.getWindow().getDecorView(),"Skalenrichtung umkehren");
            clickText(dialog.getWindow().getDecorView(),"Übernehmen");
            MetricTile gauge=findMetric(activity.getWindow().getDecorView(),"speed");gauge.reading("20","km/h",false);gauge.layout(0,0,320,360);
            Bitmap rendered=Bitmap.createBitmap(320,360,Bitmap.Config.ARGB_8888);
            // The tile background is transparent. Composite the sample over a known backdrop so
            // the pixel check observes what a rider actually sees, not an uncomposited alpha color.
            int testBackdrop=android.graphics.Color.WHITE;
            rendered.eraseColor(testBackdrop);
            // The compact speed tile defaults to a number; use a gauge only during this colour check.
            int originalDisplay=gauge.config.optInt("display",0);
            try{gauge.config.put("display",2);gauge.draw(new android.graphics.Canvas(rendered));}
            catch(Exception e){throw new RuntimeException(e);}
            finally{try{gauge.config.put("display",originalDisplay);}catch(Exception ignored){}}
            int fill=0,track=0;int paleTrack=gauge.inactiveGradientColor(.99);int expectedTrack=compositeOver(paleTrack,testBackdrop);for(int y=0;y<360;y++)for(int x=0;x<320;x++){int pixel=rendered.getPixel(x,y);if(pixel==android.graphics.Color.parseColor("#00FF00"))fill++;if(pixel==expectedTrack)track++;}rendered.recycle();
            if(fill<10||track<10||gauge.config.optInt("scale_gradient_mode")!=2||!gauge.config.optBoolean("scale_reverse"))throw new AssertionError("Three-colour scale gradient not drawn or saved: fill="+fill+", track="+track+", mode="+gauge.config.optInt("scale_gradient_mode")+", reverse="+gauge.config.optBoolean("scale_reverse"));
            MetricTile dayProbe=new MetricTile(activity,gauge.config,0xff172b40,0xffffb300,0xffb9cedb,0x00000000);
            int dayTrack=dayProbe.inactiveGradientColor(.99);
            int expectedDayTrack=ScaleColorRange.blend(android.graphics.Color.parseColor("#00FF00"),0x00000000,.78);
            if(dayTrack!=expectedDayTrack)throw new AssertionError("Light scale styling changed");
            MetricTile nightProbe=new MetricTile(activity,gauge.config,0xffffffff,0xffffb300,0xff34434d,0xff071018);
            int oldTrack=ScaleColorRange.blend(0xff34434d,0xff9ca8af,.48)|0xff000000;
            nightProbe.reading("0 W","",false);
            if(nightProbe.inactiveTrackColor(0xff34434d,55)!=ScaleColorRange.blend(oldTrack,android.graphics.Color.BLACK,.10))throw new AssertionError("Connected dark scale must be exactly 10 percent darker");
            int oldGradient=ScaleColorRange.blend(0xffff8000,oldTrack,.72);
            if(nightProbe.inactiveGradientColor(.5)!=ScaleColorRange.blend(oldGradient,android.graphics.Color.BLACK,.10))throw new AssertionError("Connected dark gradient must be exactly 10 percent darker");
            nightProbe.reading("–","",true);if(nightProbe.inactiveTrackColor(0xff34434d,55)!=oldTrack)throw new AssertionError("Disconnected scale changed");
            invoke(activity,"addTile",new Class[]{String.class},new Object[]{"consumption_500m"});
            CockpitBoard board=(CockpitBoard)findBoard(activity.getWindow().getDecorView());int index=board.tiles.length()-1;
            invoke(activity,"editBoardTile",new Class[]{int.class},new Object[]{index});dialog=(android.app.AlertDialog)member(activity,"tileDialog");
            android.widget.Spinner consumptionUnit=spinnerAfterLabel(dialog.getWindow().getDecorView(),"Verbrauchseinheit");
            if(consumptionUnit==null||consumptionUnit.getSelectedItemPosition()!=0)throw new AssertionError("Consumption unit editor default");
            consumptionUnit.setSelection(1);
            android.widget.Spinner scope=spinnerAfterLabel(dialog.getWindow().getDecorView(),"Durchschnittsbereich");
            android.widget.EditText window=inputAfterLabel(dialog.getWindow().getDecorView(),"Strecke x in Metern (1–100000)");
            if(scope.getSelectedItemPosition()!=0||!window.getText().toString().equals("500"))throw new AssertionError("Recent average defaults to last 500 m");
            window.setText("0");clickText(dialog.getWindow().getDecorView(),"Übernehmen");if(!dialog.isShowing())throw new AssertionError("Invalid average distance accepted");window.setText("1000");clickText(dialog.getWindow().getDecorView(),"Übernehmen");
            if(board.tiles.optJSONObject(index).optInt("average_window_m")!=1000)throw new AssertionError("Per-tile average distance was not saved");
            invoke(activity,"addTile",new Class[]{String.class},new Object[]{"free_text"});
            board=(CockpitBoard)findBoard(activity.getWindow().getDecorView());index=board.tiles.length()-1;
            invoke(activity,"editBoardTile",new Class[]{int.class},new Object[]{index});dialog=(android.app.AlertDialog)member(activity,"tileDialog");
            inputAfterLabel(dialog.getWindow().getDecorView(),"Freitext (max. 4000 Zeichen)").setText("Mein Roller\nT6e – Los geht’s!");
            clickText(dialog.getWindow().getDecorView(),"Übernehmen");
            if(!contains(activity.getWindow().getDecorView(),"Mein Roller\nT6e – Los geht’s!"))throw new AssertionError("Free text lost casing or line breaks");
            invoke(activity,"addTile",new Class[]{String.class},new Object[]{"image"});
        });
        String data;
        File source=new File(getTargetContext().getFilesDir(),"test-photo.png");
        Bitmap photo=Bitmap.createBitmap(1200,600,Bitmap.Config.ARGB_8888);photo.eraseColor(android.graphics.Color.GREEN);
        try(FileOutputStream out=new FileOutputStream(source)){photo.compress(Bitmap.CompressFormat.PNG,100,out);}photo.recycle();
        data=TileImage.importPhoto(getTargetContext(),android.net.Uri.fromFile(source));TileImage.validate(data);
        final String portablePhoto=data;
        checked(()->{
            try{
                CockpitBoard board=(CockpitBoard)findBoard(activity.getWindow().getDecorView());org.json.JSONObject image=board.tiles.getJSONObject(board.tiles.length()-1);
                image.put("image_data",portablePhoto).put("image_mode",1).put("caption","Mein Rollerfoto");invoke(activity,"rebuild",new Class[0],new Object[0]);
                if(!hasPhoto(activity.getWindow().getDecorView(),"Mein Rollerfoto"))throw new AssertionError("Image tile did not render");
                clickText(activity.getWindow().getDecorView(),"Speichern");
                org.json.JSONObject exported=StorageFolders.install(getTargetContext()).snapshot();StorageFolders.validateValues(exported.getJSONObject("settings"),false);
                org.json.JSONArray saved=new org.json.JSONArray(exported.getJSONObject("settings").getString("cockpit_board"));
                boolean percentConsumptionSaved=false;for(int i=0;i<saved.length();i++){org.json.JSONObject tile=saved.getJSONObject(i);if(tile.optString("key").equals("consumption_500m")&&tile.optInt("consumption_display_unit",-1)==1)percentConsumptionSaved=true;}if(!percentConsumptionSaved)throw new AssertionError("Consumption unit missing from saved settings");
                boolean oldRunning=BmsMonitorService.running;try{BmsMonitorService.running=true;long now=System.currentTimeMillis();Intent consumptionStatus=new Intent().putExtra("trip_active",true).putExtra("bms_at",now).putExtra("bms_connected",true).putExtra("wh_500m",20.0).putExtra("wh_500m_percent_10km",16.0).putExtra("consumption_window_m",1000);invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{consumptionStatus});MetricTile percentTile=findConsumptionMetric(activity.getWindow().getDecorView(),1);if(percentTile==null||!percentTile.getText().toString().equals("16,0 % / 10 km"))throw new AssertionError("Percent-per-10-km consumption display");}finally{BmsMonitorService.running=oldRunning;invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{new Intent()});}
                org.json.JSONObject speedBackup=null;for(int i=0;i<saved.length();i++)if(saved.getJSONObject(i).optString("key").equals("speed"))speedBackup=saved.getJSONObject(i);if(speedBackup==null||speedBackup.getInt("unit_font")!=16||speedBackup.getInt("font")!=20||speedBackup.getInt("unit_position")!=2)throw new AssertionError("Unit size/position missing from backup");
                if(!saved.getJSONObject(saved.length()-1).getString("image_data").equals(portablePhoto)||!saved.getJSONObject(saved.length()-2).getString("free_text").contains("T6e"))throw new AssertionError("Personal tiles absent from backup");
                ScooterProfiles.add(prefs,"Foto-Kopie",true);
                if(!prefs.getString("cockpit_board","").equals(saved.toString()))throw new AssertionError("Photo/text design not copied across profiles");
                ScooterProfiles.deleteActive(prefs);prefs.edit().remove("cockpit_board").commit();
                java.lang.reflect.Field tiles=MainActivity.class.getDeclaredField("boardTiles");tiles.setAccessible(true);tiles.set(activity,CockpitBoard.defaults());invoke(activity,"rebuild",new Class[0],new Object[0]);
            }catch(Exception e){throw new RuntimeException(e);}
        });
    }
    private static android.widget.Spinner spinnerAfterLabel(View view,String label){
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);if(child instanceof TextView&&((TextView)child).getText().toString().equals(label)&&i+1<group.getChildCount()&&group.getChildAt(i+1) instanceof android.widget.Spinner)return (android.widget.Spinner)group.getChildAt(i+1);
            android.widget.Spinner found=spinnerAfterLabel(child,label);if(found!=null)return found;
        }}return null;
    }
    private static boolean scrollAccessible(android.view.accessibility.AccessibilityNodeInfo node){
        if(node.isScrollable()&&node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))return true;
        for(int i=0;i<node.getChildCount();i++){android.view.accessibility.AccessibilityNodeInfo child=node.getChild(i);if(child!=null&&scrollAccessible(child))return true;}return false;
    }
    private static Object member(Object object,String name){try{java.lang.reflect.Field f=object.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(object);}catch(Exception e){throw new RuntimeException(e);}}
    private static android.widget.EditText inputAfterLabel(View view,String label){
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);if(child instanceof TextView&&((TextView)child).getText().toString().equals(label)&&i+1<group.getChildCount()&&group.getChildAt(i+1) instanceof android.widget.EditText)return (android.widget.EditText)group.getChildAt(i+1);
            android.widget.EditText found=inputAfterLabel(child,label);if(found!=null)return found;
        }}return null;
    }
    private static boolean hasPhoto(View view,String description){if(view instanceof android.widget.ImageView&&view.getContentDescription()!=null&&description.contentEquals(view.getContentDescription())&&((android.widget.ImageView)view).getDrawable()!=null)return true;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)if(hasPhoto(group.getChildAt(i),description))return true;}return false;}
    private void profileCheck(SharedPreferences prefs)throws Exception{
        String first=prefs.getString(ScooterProfiles.ACTIVE,"");String board=CockpitBoard.defaults().toString();
        prefs.edit().putString("total_km","123.45").putString("header_color","#42A5F5").putString("temp1_label","BMS (vermutet)").putString("cockpit_board",board).putString("temperature_history","[]").putLong("last_started_at",123456).putString("trips_tree","content://first").commit();
        ScooterProfiles.add(prefs,"Zweiter Scooter",true);String second=prefs.getString(ScooterProfiles.ACTIVE,"");
        if(prefs.contains("device_address")||prefs.contains("total_km")||prefs.contains("last_started_at")||prefs.contains("trips_tree"))throw new AssertionError("Copied profile retained scooter identity/history");
        if(!prefs.getString("header_color","").equals("#42A5F5")||!prefs.getString("cockpit_board","").equals(board))throw new AssertionError("Copied profile lost design");
        prefs.edit().putString("total_km","7").putString("device_address","02:00:00:00:00:02").commit();
        ScooterProfiles.switchTo(prefs,first);
        if(!prefs.getString("total_km","").equals("123.45")||!prefs.getString("device_address","").equals("02:00:00:00:00:01")||prefs.getLong("last_started_at",0)!=123456||!prefs.getString("trips_tree","").equals("content://first"))throw new AssertionError("Profile restore mixed scooter data");
        boolean old=BmsMonitorService.running;BmsMonitorService.running=true;boolean blocked=false;try{ScooterProfiles.switchTo(prefs,second);}catch(Exception expected){blocked=true;}finally{BmsMonitorService.running=old;}if(!blocked)throw new AssertionError("Profile switch during readiness");
        prefs.edit().remove("trips_tree").remove("last_started_at").remove("temp1_label").commit();
        StorageFolders.validateProfiles(ScooterProfiles.export(prefs),first);
        org.json.JSONArray invalid=ScooterProfiles.export(prefs);invalid.getJSONObject(1).put("id",first);boolean rejected=false;try{StorageFolders.validateProfiles(invalid,first);}catch(Exception expected){rejected=true;}if(!rejected)throw new AssertionError("Duplicate profile id accepted");
    }
    private void storageCheck(SharedPreferences prefs)throws Exception{
        StorageFolders storage=StorageFolders.install(getTargetContext());String tree="content://de.wortmonster.jbdtrigger.test.documents/tree/root";
        getTargetContext().startActivity(new Intent().setComponent(new android.content.ComponentName(getContext(),TestGrantActivity.class)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        SecurityException grantFailure=null;
        for(int attempt=0;attempt<80;attempt++){
            try{getTargetContext().getContentResolver().takePersistableUriPermission(android.net.Uri.parse(tree),Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);grantFailure=null;break;}
            catch(SecurityException e){grantFailure=e;Thread.sleep(100);}
        }if(grantFailure!=null)throw grantFailure;
        org.json.JSONArray portable=CockpitBoard.load(prefs);int bottom=0;for(int i=0;i<portable.length();i++)bottom=Math.max(bottom,portable.getJSONObject(i).getInt("y")+portable.getJSONObject(i).getInt("h"));
        String photo=TileImage.importPhoto(getTargetContext(),android.net.Uri.fromFile(new File(getTargetContext().getFilesDir(),"test-photo.png")));
        portable.put(CockpitBoard.position(CockpitLayout.tile("image").put("image_data",photo),0,bottom,6,3));
        portable.put(CockpitBoard.position(CockpitLayout.tile("free_text").put("free_text","Mein Roller – T6e"),6,bottom,6,3));
        CockpitBoard.validate(portable);prefs.edit().putString("cockpit_board",portable.toString()).commit();
        storage.choose(StorageFolders.SETTINGS,tree,false);
        android.net.Uri uri=StorageFolders.document(getTargetContext(),tree,StorageFolders.NAME,false,"application/json");
        if(uri==null)throw new AssertionError("SAF settings snapshot missing");
        String written="";for(int attempt=0;attempt<40&&written.trim().isEmpty();attempt++){written=StorageFolders.read(getTargetContext(),uri);if(written.trim().isEmpty())Thread.sleep(50);}
        if(written.trim().isEmpty())throw new AssertionError("SAF settings snapshot remained empty after write");
        org.json.JSONObject document=new org.json.JSONObject(written);
        if(!document.getJSONObject("settings").getString("header_name").equals("Mein Joyor"))throw new AssertionError("Header stored in settings");
        if(!document.getJSONObject("settings").getString("total_km").equals("123.45"))throw new AssertionError("SAF settings write");
        if(document.getInt("version")!=2||document.getJSONArray("profiles").length()!=2)throw new AssertionError("Multi-scooter backup");
        String savedLayout=document.getJSONObject("settings").getString("cockpit_board");CockpitBoard.validate(new org.json.JSONArray(savedLayout));
        // Isolate deliberately invalid fixtures from the automatic settings backup.
        // Otherwise an asynchronous save can overwrite the valid import source with "[]".
        String settingsTree=prefs.getString(StorageFolders.SETTINGS,"");
        prefs.edit().putString(StorageFolders.SETTINGS,"").commit();
        ((android.os.Handler)member(storage,"main")).removeCallbacks((Runnable)member(storage,"saveTask"));
        ((java.util.concurrent.ExecutorService)member(storage,"worker")).submit(()->{}).get(10,java.util.concurrent.TimeUnit.SECONDS);
        try{
            prefs.edit().putString("total_km","987.65").putString("cockpit_board","[]").commit();storage.importSettings(tree);
            if(!prefs.getString("total_km","").equals("123.45"))throw new AssertionError("SAF import");
            if(!prefs.getString("cockpit_board","").equals(savedLayout))throw new AssertionError("SAF layout import");
            document.put("version",99);StorageFolders.write(getTargetContext(),uri,document.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            boolean rejected=false;try{storage.importSettings(tree);}catch(Exception e){rejected=true;}
            if(!rejected||!prefs.getString("total_km","").equals("123.45"))throw new AssertionError("Invalid import should preserve settings");
            StorageFolders.write(getTargetContext(),uri,storage.snapshot().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }finally{prefs.edit().putString(StorageFolders.SETTINGS,settingsTree).commit();}
        File trip=new File(getTargetContext().getFilesDir(),"test-trip.csv");try(FileOutputStream output=new FileOutputStream(trip)){output.write("trip;980".getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        String bad="content://de.wortmonster.jbdtrigger.test.documents/tree/readonly";
        storage.exportTrip(bad,trip);Thread.sleep(500);
        if(!trip.isFile()||new org.json.JSONArray(prefs.getString("pending_exports","[]")).length()!=1)throw new AssertionError("Failed export must retain local file and retry job");
        // Retarget this test job to a writable tree, then retry the actual persisted queue.
        org.json.JSONArray jobs=new org.json.JSONArray(prefs.getString("pending_exports","[]"));jobs.getJSONObject(0).put("tree",tree);prefs.edit().putString("pending_exports",jobs.toString()).commit();storage.retry();
        if(new org.json.JSONArray(prefs.getString("pending_exports","[]")).length()!=0)throw new AssertionError("Retry queue not cleared");
        android.net.Uri copied=StorageFolders.document(getTargetContext(),tree,"test-trip.csv",false,"text/csv");if(copied==null||!StorageFolders.read(getTargetContext(),copied).equals("trip;980"))throw new AssertionError("SAF trip copy");
        File localTrips=TripImporter.folder(getTargetContext(),prefs);if(localTrips.exists()){File[] old=localTrips.listFiles();if(old!=null)for(File file:old)if(file.getName().startsWith("folder_import_test_"))file.delete();}
        long now=System.currentTimeMillis();long[] starts={now-40L*86400000L,now-10L*86400000L};
        for(int i=0;i<starts.length;i++){
            String stem="folder_import_test_"+i;long start=starts[i];
            org.json.JSONObject metadata=new org.json.JSONObject().put("scooter_id","old-profile").put("scooter_name","Alter Roller").put("started_at",start).put("ended_at",start+60000).put("moving_ms",50000).put("standing_ms",10000).put("distance_m",1234+i).put("max_speed_kmh",20+i).put("ascent_m",5).put("energy_wh",30).put("max_power_w",400);
            android.net.Uri metaUri=StorageFolders.document(getTargetContext(),tree,stem+".json",true,"application/json");StorageFolders.write(getTargetContext(),metaUri,metadata.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String csvText="Zeit;Breite;Laenge;Genauigkeit_m;Geschwindigkeit_kmh;Hoehe_m;BMS_Prozent;Spannung_V;Strom_A;Entnahme_W;Energie_Wh;Maximale_Fahrtleistung_W;Aussentemperatur_C;Temp1_C;Temp2_C\n"+java.time.Instant.ofEpochMilli(start)+";49.0000000;8.0000000;5;12;100;;;;;;;;;;\n"+java.time.Instant.ofEpochMilli(start+60000)+";49.0010000;8.0010000;5;18;105;;;;;;;;;;\n";
            android.net.Uri csvUri=StorageFolders.document(getTargetContext(),tree,stem+".csv",true,"text/csv");StorageFolders.write(getTargetContext(),csvUri,csvText.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if(i==0){android.net.Uri gpxUri=StorageFolders.document(getTargetContext(),tree,stem+".gpx",true,"application/gpx+xml");StorageFolders.write(getTargetContext(),gpxUri,"<gpx/>".getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        }
        TripFolderImporter.Summary first=TripFolderImporter.importFolder(getTargetContext(),prefs,android.net.Uri.parse(tree));if(first.found!=2||first.imported!=2||first.duplicates!=0)throw new AssertionError("Full folder import did not add both rides");
        TripFolderImporter.Summary repeat=TripFolderImporter.importFolder(getTargetContext(),prefs,android.net.Uri.parse(tree));if(repeat.imported!=0||repeat.duplicates!=2)throw new AssertionError("Repeated folder import must skip duplicates");
        java.util.List<TripJournal.Ride> all=TripJournal.list(getTargetContext(),prefs,0),recent=TripJournal.list(getTargetContext(),prefs,30);if(all.size()!=2||recent.size()!=1)throw new AssertionError("Complete journal view or date filter");
        if(!all.get(0).metadata.getString("scooter_id").equals(prefs.getString(ScooterProfiles.ACTIVE,""))||!all.get(0).metadata.getString("scooter_name").equals(ScooterProfiles.name(prefs)))throw new AssertionError("Imported rides not assigned to active scooter");
        prefs.edit().remove(StorageFolders.SETTINGS).apply();
    }
    private static TextView findText(View view,String text){if(view instanceof TextView&&((TextView)view).getText().toString().equals(text))return (TextView)view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){TextView found=findText(group.getChildAt(i),text);if(found!=null)return found;}}return null;}
    private static MetricTile findMetric(View v,String key){if(v instanceof MetricTile && ((MetricTile)v).key.equals(key))return (MetricTile)v;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){MetricTile found=findMetric(g.getChildAt(i),key);if(found!=null)return found;}}return null;}
    private static MetricTile findConsumptionMetric(View view,int displayUnit){if(view instanceof MetricTile){MetricTile tile=(MetricTile)view;if(tile.key.equals("consumption_500m")&&tile.config.optInt("consumption_display_unit",0)==displayUnit)return tile;}if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){MetricTile found=findConsumptionMetric(group.getChildAt(i),displayUnit);if(found!=null)return found;}}return null;}
    private static double testContrast(int foreground,int background){
        double a=testLuminance(foreground),b=testLuminance(background);
        return (Math.max(a,b)+.05)/(Math.min(a,b)+.05);
    }
    private static double testLuminance(int color){
        double r=testLinear(android.graphics.Color.red(color)/255d),g=testLinear(android.graphics.Color.green(color)/255d),b=testLinear(android.graphics.Color.blue(color)/255d);
        return .2126*r+.7152*g+.0722*b;
    }
    private static double testLinear(double value){return value<=.04045?value/12.92:Math.pow((value+.055)/1.055,2.4);}
    private static int tileBackground(MetricTile tile){return ((android.graphics.drawable.GradientDrawable)((View)tile.getParent()).getBackground()).getColor().getDefaultColor();}
    private void checked(Runnable task) throws Throwable {
        AtomicReference<Throwable> error=new AtomicReference<>();
        runOnMainSync(()->{try{task.run();}catch(Throwable t){error.set(t);}});
        if(error.get()!=null)throw error.get();waitForIdleSync();
    }
    private void awaitMainThreadCondition(String failure,java.util.function.BooleanSupplier condition)throws Throwable {
        long deadline=android.os.SystemClock.uptimeMillis()+5000;
        AtomicReference<Boolean> ready=new AtomicReference<>(false);
        do {
            checked(()->ready.set(condition.getAsBoolean()));
            if(ready.get())return;
            Thread.sleep(50);
        }while(android.os.SystemClock.uptimeMillis()<deadline);
        throw new AssertionError(failure);
    }
    private void statusBarCheck(Activity activity,SharedPreferences prefs)throws Throwable {
        final int expected=0xff000000|android.graphics.Color.parseColor(prefs.getString("app_background","#0B1015"));
        final boolean darkIcons=testContrast(android.graphics.Color.BLACK,expected)>testContrast(android.graphics.Color.WHITE,expected);
        final int[] statusHeight=new int[1];
        checked(()->{
            View decor=activity.getWindow().getDecorView();
            if(androidx.core.view.WindowCompat.getInsetsController(activity.getWindow(),decor).isAppearanceLightStatusBars()!=darkIcons)throw new AssertionError("Status symbols do not match their background");
            androidx.core.view.WindowInsetsCompat insets=androidx.core.view.ViewCompat.getRootWindowInsets(decor);
            if(insets==null)throw new AssertionError("Status-bar insets missing");
            statusHeight[0]=insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars()).top;
        });
        if(statusHeight[0]<=0)throw new AssertionError("Status bar should remain visible");
        Thread.sleep(300);
        Bitmap bitmap=getUiAutomation().takeScreenshot();
        if(bitmap==null)throw new AssertionError("Status-bar screenshot missing");
        try{
            for(int numerator:new int[]{2,3}){
                int visible=bitmap.getPixel(bitmap.getWidth()*numerator/6,statusHeight[0]/2);
                if((visible&0x00ffffff)!=(expected&0x00ffffff)||testContrast(darkIcons?android.graphics.Color.BLACK:android.graphics.Color.WHITE,visible)<4.5)throw new AssertionError("Rendered status bar has unreadable contrast: "+Integer.toHexString(visible));
            }
        }finally{bitmap.recycle();}
    }
    private void statusBarLaunchCheck(Activity previous,SharedPreferences prefs)throws Throwable {
        Activity current=previous;
        for(boolean light:new boolean[]{true,false}){
            Activity closing=current;
            checked(()->{try{CockpitTheme.apply(prefs,light,false);prefs.edit().commit();closing.finish();}catch(Exception e){throw new RuntimeException(e);}});
            current=startActivitySync(new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();statusBarCheck(current,prefs);screenshot(light?"status-bar-light-launch.png":"status-bar-dark-launch.png");
            Activity launched=current;
            // A custom gradient must not undo the status-bar contrast, including after scrolling.
            checked(()->{prefs.edit().putBoolean("background_gradient_enabled",true).putString("background_gradient_start",light?"#000000":"#FFFFFF").putString("background_gradient_end",light?"#000000":"#FFFFFF").commit();invoke(launched,"rebuild",new Class[0],new Object[0]);});
            statusBarCheck(current,prefs);
            checked(()->findScrollView(launched.getWindow().getDecorView()).fullScroll(View.FOCUS_DOWN));
            statusBarCheck(current,prefs);
        }
    }
    private void systemInsetsCheck(Activity activity){
        ViewGroup content=activity.findViewById(android.R.id.content);
        android.widget.ScrollView scroll=(android.widget.ScrollView)content.getChildAt(0);
        androidx.core.view.WindowInsetsCompat actual=androidx.core.view.ViewCompat.getRootWindowInsets(scroll);
        if(actual==null)throw new AssertionError("System insets missing");
        int types=androidx.core.view.WindowInsetsCompat.Type.systemBars()|androidx.core.view.WindowInsetsCompat.Type.displayCutout();
        androidx.core.graphics.Insets safe=actual.getInsets(types);
        if(scroll.getPaddingTop()!=safe.top||scroll.getPaddingBottom()!=safe.bottom||scroll.getPaddingLeft()!=safe.left||scroll.getPaddingRight()!=safe.right||!scroll.getClipToPadding())throw new AssertionError("System bars or cutout overlap scroll viewport");
        TextView heading=findText(content,"ScootPit BMS");int[] position=new int[2];heading.getLocationOnScreen(position);
        if(position[1]<safe.top)throw new AssertionError("App header behind status bar");
        androidx.core.view.WindowInsetsCompat simulated=new androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars(),androidx.core.graphics.Insets.of(0,30,0,48))
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout(),androidx.core.graphics.Insets.of(24,60,12,0)).build();
        try{
            for(int i=0;i<2;i++)androidx.core.view.ViewCompat.dispatchApplyWindowInsets(scroll,simulated);
            if(scroll.getPaddingLeft()!=24||scroll.getPaddingTop()!=60||scroll.getPaddingRight()!=12||scroll.getPaddingBottom()!=48)throw new AssertionError("Cutout/system bar padding accumulated or missing");
        }finally{androidx.core.view.ViewCompat.dispatchApplyWindowInsets(scroll,actual);}
    }
    private void unitFontRenderCheck(Activity activity) {
        try {
            for(int arrangement:new int[]{1,2})for(int display:new int[]{0,1,2})for(int position:new int[]{0,1,2,3}){
                org.json.JSONObject config=new org.json.JSONObject().put("key","speed").put("font",40).put("unit_font",8).put("unit_position",position).put("display",display).put("arrangement",arrangement).put("show_title",false).put("show_note",false);
                MetricTile metric=new MetricTile(activity,config,0xffffffff,0xffffb300,0xff35434d,0);metric.layout(0,0,640,320);metric.reading("18,2","km/h",false);
                Bitmap small=Bitmap.createBitmap(640,320,Bitmap.Config.ARGB_8888),large=Bitmap.createBitmap(640,320,Bitmap.Config.ARGB_8888);
                metric.draw(new android.graphics.Canvas(small));config.put("unit_font",80);MetricTile larger=new MetricTile(activity,config,0xffffffff,0xffffb300,0xff35434d,0);larger.layout(0,0,640,320);larger.reading("18,2","km/h",false);larger.draw(new android.graphics.Canvas(large));
                int changed=0;for(int y=0;y<320;y++)for(int x=0;x<640;x++)if(small.getPixel(x,y)!=large.getPixel(x,y))changed++;
                small.recycle();large.recycle();if(changed<20||config.getInt("font")!=40||!metric.getContentDescription().toString().contains("18,2")||!metric.getContentDescription().toString().contains("km/h"))throw new AssertionError("Unit font not independent in layout "+arrangement+"/"+display+"/"+position);
            }
            org.json.JSONArray invalid=CockpitBoard.defaults();invalid.getJSONObject(0).put("unit_font",81);
            boolean rejected=false;try{CockpitBoard.validate(invalid);}catch(Exception expected){rejected=true;}
            if(!rejected)throw new AssertionError("Invalid imported unit font accepted");
            invalid.getJSONObject(0).put("unit_font",16).put("unit_position",4);rejected=false;
            try{CockpitBoard.validate(invalid);}catch(Exception expected){rejected=true;}
            if(!rejected)throw new AssertionError("Invalid imported unit position accepted");
        }catch(Exception e){throw new RuntimeException(e);}
    }
    private void waitForDialogFocus(Activity activity,String field)throws Throwable {
        AtomicReference<Boolean> focused=new AtomicReference<>(false);
        for(int attempt=0;attempt<100;attempt++){
            checked(()->{android.app.AlertDialog dialog=(android.app.AlertDialog)member(activity,field);focused.set(dialog!=null&&dialog.isShowing()&&dialog.getWindow().getDecorView().hasWindowFocus());});
            if(focused.get())return;Thread.sleep(50);
        }throw new AssertionError("Dialog did not receive input focus: "+field);
    }
    private void batterySettingsCheck(Activity activity)throws Throwable {
        checked(()->invoke(activity,"showSettings",new Class[0],new Object[0]));
        checked(()->{
            android.app.AlertDialog menu=(android.app.AlertDialog)member(activity,"settingsDialog");
            menu.getListView().performItemClick(menu.getListView().getChildAt(8),8,8);
            android.app.AlertDialog status=(android.app.AlertDialog)member(activity,"batteryDialog");
            boolean exempt=activity.getSystemService(android.os.PowerManager.class).isIgnoringBatteryOptimizations(activity.getPackageName());
            TextView message=status.findViewById(android.R.id.message);
            if(!status.isShowing()||message==null||!message.getText().toString().contains(exempt?"bereits von":"ist für ScootPit BMS aktiv"))throw new AssertionError("Battery menu did not show current status");
        });
        waitForDialogFocus(activity,"batteryDialog");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);waitForIdleSync();
        waitForDialogFocus(activity,"settingsDialog");
        checked(()->{
            android.app.AlertDialog menu=(android.app.AlertDialog)member(activity,"settingsDialog");
            if(!menu.isShowing())throw new AssertionError("Battery back lost settings menu");menu.dismiss();
        });
        batteryActionCheck(activity,false,android.app.AlertDialog.BUTTON_POSITIVE,android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
        batteryActionCheck(activity,true,android.app.AlertDialog.BUTTON_POSITIVE,android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        batteryActionCheck(activity,true,android.app.AlertDialog.BUTTON_NEUTRAL,android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
    }
    private void batteryActionCheck(Activity activity,boolean exempt,int button,String action)throws Throwable {
        android.content.IntentFilter filter=new android.content.IntentFilter(action);
        if(!action.equals(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))filter.addDataScheme("package");
        ActivityMonitor monitor=addMonitor(filter,new ActivityResult(Activity.RESULT_CANCELED,null),true);
        try {
            checked(()->invoke(activity,"showBatterySettings",new Class[]{boolean.class},new Object[]{exempt}));
            checked(()->{
                android.app.AlertDialog dialog=(android.app.AlertDialog)member(activity,"batteryDialog");
                TextView message=dialog.findViewById(android.R.id.message);
                if(message==null||!message.getText().toString().contains(exempt?"bereits von":"ist für ScootPit BMS aktiv"))throw new AssertionError("Battery status branch");
                dialog.getButton(button).performClick();
            });
            if(monitor.getHits()!=1)throw new AssertionError("Battery settings action missing: "+action);
        } finally {removeMonitor(monitor);}
    }
    private void coastingAndStopCheck(SharedPreferences prefs)throws Throwable {
        checked(()->{
            BmsMonitorService service=BmsMonitorService.liveService;if(service==null)throw new AssertionError("Live service missing");
            boolean weather=prefs.getBoolean("weather_enabled",true);String total=prefs.getString("total_km","0");
            long start=System.currentTimeMillis();
            try{
                prefs.edit().putBoolean("weather_enabled",false).commit();
                TripRecorder recorder=new TripRecorder(getTargetContext(),start);
                setMember(service,"recorder",recorder);setMember(service,"tripStartedAt",start);setMember(service,"lastPacket",start);
                setMember(service,"active",false);setMember(service,"current",0.0);setMember(service,"lastLocation",null);
                android.location.Location one=new android.location.Location("gps");one.setLatitude(49);one.setLongitude(8);one.setAccuracy(3);one.setSpeed(3);one.setSpeedAccuracyMetersPerSecond(.3f);one.setTime(start);one.setElapsedRealtimeNanos(android.os.SystemClock.elapsedRealtimeNanos());
                invoke(service,"acceptLocation",new Class[]{android.location.Location.class},new Object[]{one});
                android.location.Location two=new android.location.Location(one);two.setLatitude(49.000025);two.setSpeed(2);two.setTime(start+1000);two.setElapsedRealtimeNanos(one.getElapsedRealtimeNanos()+1000000000L);
                invoke(service,"acceptLocation",new Class[]{android.location.Location.class},new Object[]{two});
                Intent status=BmsMonitorService.latestStatus;
                if(Math.abs(status.getDoubleExtra("speed_kmh",0)-7.2)>.01||status.getDoubleExtra("distance_m",0)<2)throw new AssertionError("Coasting lost speed/distance without current");
                RideMotion motion=(RideMotion)member(service,"motion");long now=android.os.SystemClock.elapsedRealtime();motion.reset();for(long at=now-45000;at<=now;at+=1000)motion.fix(at,0,true);
                ((Runnable)member(service,"clock")).run();
                if(!BmsMonitorService.latestStatus.getBooleanExtra("trip_active",false)||!BmsMonitorService.latestStatus.getBooleanExtra("trip_paused",false)||!BmsMonitorService.running||member(service,"recorder")!=recorder)throw new AssertionError("Stillstand must pause the same trip and retain readiness");
                setMember(service,"tripPausedAt",System.currentTimeMillis()-120000);
                long previousStanding=(Long)member(service,"standingMs");
                invoke(service,"resumeTrip",new Class[]{long.class},new Object[]{System.currentTimeMillis()});
                if(member(service,"recorder")!=recorder||(Long)member(service,"tripPausedAt")!=0||(Long)member(service,"standingMs")<previousStanding+119000)throw new AssertionError("Continuation must retain trip and include pause in standing time");
                automaticManualResumeCheck(service,recorder);
                setMember(service,"energyWh",12.0);setMember(service,"maxPowerW",500.0);
                now=android.os.SystemClock.elapsedRealtime();motion.reset();for(long at=now-45000;at<=now;at+=1000)motion.fix(at,0,true);
                ((Runnable)member(service,"clock")).run();
                long pauseAt=(Long)member(service,"tripPausedAt");
                setMember(service,"energyWh",14.0);setMember(service,"pauseEndMs",0L);
                ((Runnable)member(service,"clock")).run();setMember(service,"pauseEndMs",600000L);
                if(BmsMonitorService.latestStatus.getBooleanExtra("trip_active",true)||prefs.getLong("last_ended_at",0)!=pauseAt||Double.parseDouble(prefs.getString("last_energy_wh","0"))!=12.0)throw new AssertionError("Long pause must finish at pause start and exclude later idle energy");
                java.util.List<TripJournal.Ride> rides=TripJournal.list(getTargetContext(),prefs,7);TripJournal.Ride found=null;for(TripJournal.Ride r:rides)if(r.start==start)found=r;
                if(found==null)throw new AssertionError("Auto-ended ride missing");
                found.csv.delete();found.gpx.delete();new File(found.csv.getParent(),found.csv.getName().replace(".csv",".json")).delete();
            }catch(Exception e){throw new RuntimeException(e);}finally{prefs.edit().putBoolean("weather_enabled",weather).putString("total_km",total).apply();}
        });
    }
    private void automaticManualResumeCheck(BmsMonitorService service,Object recorder)throws Exception{
        RideResumeGate thresholdCheck=new RideResumeGate();
        if(thresholdCheck.update(1000,.99,.3,10,true)||thresholdCheck.update(2000,1.0,.3,10,true)
                ||thresholdCheck.update(4499,1.0,.3,10,true)||!thresholdCheck.update(4500,1.0,.3,10,true))
            throw new AssertionError("Automatic resume must require sufficient current and sustained riding speed");
        long now=System.currentTimeMillis();
        setMember(service,"activeAmps",.3);setMember(service,"current",-2.0);setMember(service,"gpsAt",now);
        setMember(service,"pausedGpsSpeedKmh",10.0);setMember(service,"tripPausedAt",now-60000);
        setMember(service,"manualTripPause",true);setMember(service,"manualPauseStartedAt",now-60000);
        RideResumeGate gate=(RideResumeGate)member(service,"resumeGate");
        setMember(gate,"candidateSince",now-3000);setMember(gate,"lastSample",now-500);
        setMember(service,"dischargeEnabled",false);invoke(service,"evaluateCurrent",new Class[0],new Object[0]);
        if((Long)member(service,"tripPausedAt")==0||!(Boolean)member(service,"manualTripPause")||member(service,"recorder")!=recorder)
            throw new AssertionError("Turning load output off must keep a manual ride pause");
        now=System.currentTimeMillis();setMember(service,"gpsAt",now);setMember(service,"pausedGpsSpeedKmh",10.0);
        setMember(gate,"candidateSince",now-3000);setMember(gate,"lastSample",now-500);
        setMember(service,"dischargeEnabled",true);invoke(service,"evaluateCurrent",new Class[0],new Object[0]);
        if((Long)member(service,"tripPausedAt")!=0||(Boolean)member(service,"manualTripPause")||!(Boolean)member(service,"active")||member(service,"recorder")!=recorder)
            throw new AssertionError("A manually paused trip must resume automatically after output and ride detection return");
        setMember(service,"current",0.0);
    }
    private static int compositeOver(int foreground,int background){
        int alpha=android.graphics.Color.alpha(foreground),inverse=255-alpha;
        return android.graphics.Color.rgb(
            (android.graphics.Color.red(foreground)*alpha+android.graphics.Color.red(background)*inverse+127)/255,
            (android.graphics.Color.green(foreground)*alpha+android.graphics.Color.green(background)*inverse+127)/255,
            (android.graphics.Color.blue(foreground)*alpha+android.graphics.Color.blue(background)*inverse+127)/255);
    }
    private static void setMember(Object target,String name,Object value)throws Exception{java.lang.reflect.Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);}
    private void dischargeFeedbackCheck(Activity activity)throws Throwable {
        checked(()->{
            invoke(activity,"renderDischarge",new Class[]{Intent.class},new Object[]{new Intent()
                    .putExtra("bms_connected",true).putExtra("bms_at",System.currentTimeMillis()).putExtra("discharge_enabled",true)});
            android.widget.Switch output=(android.widget.Switch)member(activity,"dischargeSwitch");
            if(!output.isEnabled()||!output.isChecked())throw new AssertionError("Output control test fixture");
            output.performClick();
            android.app.AlertDialog confirm=(android.app.AlertDialog)member(activity,"dischargeConfirmDialog");
            if(confirm==null||!confirm.isShowing())throw new AssertionError("Output control confirmation did not open");
            TextView explanation=confirm.findViewById(android.R.id.message);
            if(explanation==null||!explanation.getText().toString().contains("0,15 A")||explanation.getText().toString().contains("Referenz"))
                throw new AssertionError("Lock confirmation must describe the direct current check without calibration");
        });
        screenshot("bms-sperren-1.6.12.png");
        checked(()->((android.app.AlertDialog)member(activity,"dischargeConfirmDialog")).getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick());
        // Main-loop idleness does not await service delivery and its status broadcast.
        awaitMainThreadCondition("The service did not return the lock rejection within 5 seconds",
                ()->{
                    android.app.AlertDialog result=(android.app.AlertDialog)member(activity,"dischargeResultDialog");
                    return result!=null&&result.isShowing();
                });
        checked(()->{
            android.app.AlertDialog result=(android.app.AlertDialog)member(activity,"dischargeResultDialog");
            if(result==null||!result.isShowing()||!contains(result.getWindow().getDecorView(),"Frische BMS-Verbindung erforderlich"))
                throw new AssertionError("A rejected lock must show its reason after the user confirms");
            if((Long)member(activity,"pendingDischargeRequestId")!=0)throw new AssertionError("Completed request was not consumed");
            result.dismiss();
            invoke(activity,"renderDischarge",new Class[]{Intent.class},new Object[]{BmsMonitorService.latestStatus});
            if(result.isShowing())throw new AssertionError("A repeated status reopened an already handled result");
            try{setMember(activity,"pendingDischargeRequestId",12345L);setMember(activity,"pendingDischargeEnabled",false);}catch(Exception e){throw new RuntimeException(e);}
            Intent other=new Intent().putExtra("control_result_id",12344L).putExtra("control_result_message","Unrelated result");
            invoke(activity,"renderDischarge",new Class[]{Intent.class},new Object[]{other});
            if((Long)member(activity,"pendingDischargeRequestId")!=12345L||result.isShowing())throw new AssertionError("Unrelated result consumed a pending command");
            Bundle saved=new Bundle();invoke(activity,"onSaveInstanceState",new Class[]{Bundle.class},new Object[]{saved});
            if(saved.getLong("pending_discharge_request_id")!=12345L)throw new AssertionError("Pending command not saved across rotation");
            String reason=JbdControl.rejection(true,false,false,true,false,0,0.01,1000,0);
            Intent missing=new Intent().putExtra("control_result_id",12345L).putExtra("control_result_message",reason);
            invoke(activity,"renderDischarge",new Class[]{Intent.class},new Object[]{missing});
            android.app.AlertDialog waiting=(android.app.AlertDialog)member(activity,"dischargeResultDialog");
            if(reason==null||!waiting.isShowing()||!contains(waiting.getWindow().getDecorView(),reason)||reason.contains("Referenz"))
                throw new AssertionError("The low-load waiting hint must be visible without requesting calibration");
        });
        screenshot("bms-sperrhinweis-1.6.12.png");
        checked(()->{
            android.app.AlertDialog result=(android.app.AlertDialog)member(activity,"dischargeResultDialog");result.dismiss();
            try{setMember(activity,"pendingDischargeRequestId",12346L);}catch(Exception e){throw new RuntimeException(e);}
            invoke(activity,"renderDischarge",new Class[]{Intent.class},new Object[]{new Intent()
                    .putExtra("control_result_id",12346L).putExtra("control_result_success",true)
                    .putExtra("control_result_message","Schaltvorgang vom BMS bestätigt")});
            if((Long)member(activity,"pendingDischargeRequestId")!=0||result.isShowing())throw new AssertionError("Successful result handled as a failure");
            invoke(activity,"renderDischarge",new Class[]{Intent.class},new Object[]{new Intent()
                    .putExtra("bms_connected",true).putExtra("bms_at",System.currentTimeMillis()).putExtra("discharge_enabled",true)
                    .putExtra("display_current_a",0.0).putExtra("display_current_resolution_a",0.0)});
            TextView note=(TextView)member(activity,"dischargeNote");
            if(!note.getText().toString().equals("Lastausgang ein · zum Sperren tippen"))throw new AssertionError("Old missing-reference state still blocks the output UI");
            invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{new Intent().putExtra("bms_connected",false).putExtra("plant_message","Zentrale liest das BMS")});
            android.widget.Switch acquire=(android.widget.Switch)member(activity,"dischargeSwitch");
            if(!acquire.isEnabled()||acquire.isChecked()||!note.getText().toString().contains("automatisch angefordert"))throw new AssertionError("An explicit unlock must remain available before the riding phone owns the BMS");
        });
    }
    private void connectionDiagnosticsCheck(Activity activity)throws Throwable {
        long now=android.os.SystemClock.elapsedRealtime();
        ConnectionDiagnostics.TRACE.start(Math.max(0,now-5200));
        ConnectionDiagnostics.TRACE.note(now-4700,"Beispielablauf – keine echte BMS-Verbindung");
        ConnectionDiagnostics.TRACE.note(now-4000,"Bekanntes BMS erstmals empfangen: -61 dBm");
        ConnectionDiagnostics.TRACE.note(now-1000,"Empfang bestätigt: -60 dBm (Schwelle -75 dBm)");
        ConnectionDiagnostics.TRACE.note(now,"Erste gültige BMS-Daten nach 820 ms ab Verbindungsversuch");
        String report=ConnectionDiagnostics.report(activity);
        if(!report.contains("API "+android.os.Build.VERSION.SDK_INT)||!report.contains("+5,2 s")
                ||report.matches("(?s).*(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}.*"))
            throw new AssertionError("Connection report is missing device/timing information or exposes an address");
        checked(()->{
            invoke(activity,"connectionDiagnostics",new Class[0],new Object[0]);
            android.app.AlertDialog dialog=(android.app.AlertDialog)member(activity,"diagnosticsDialog");
            if(dialog==null||!dialog.isShowing()||!contains(dialog.getWindow().getDecorView(),"Verbindungsdiagnose")
                    ||!contains(dialog.getWindow().getDecorView(),"Aktualisieren")
                    ||dialog.getButton(-1)==null||dialog.getButton(-3)==null)
                throw new AssertionError("Connection report cannot be opened, refreshed, copied and shared");
        });
        waitForIdleSync();
        android.graphics.Bitmap screenshot=getUiAutomation().takeScreenshot();
        File directory=new File(getTargetContext().getExternalFilesDir(null),"screenshots");directory.mkdirs();
        try(java.io.FileOutputStream output=new java.io.FileOutputStream(new File(directory,"verbindungsdiagnose.png"))){
            screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output);
        }finally{screenshot.recycle();}
        checked(()->((android.app.AlertDialog)member(activity,"diagnosticsDialog")).dismiss());
    }

    private void officialVersionCheck(Activity activity,SharedPreferences prefs)throws Throwable {
        SharedPreferences test=getTargetContext().getSharedPreferences("v100-test",0);test.edit().clear().commit();
        checked(()->{
            try{
                ScooterProfiles.install(test);test.edit().putString("device_address","02:00:00:00:02:01").putString("routine_start_title","Tour beginnt").commit();
                String first=test.getString(ScooterProfiles.ACTIVE,"");DistanceCounters.add(test,1200,System.currentTimeMillis());
                if(Math.abs(DistanceCounters.daily(test,System.currentTimeMillis())-1.2)>.001||DistanceCounters.number(test,"tour_km")!=1.2)throw new AssertionError("Independent counters");
                if(DistanceCounters.daily(test,System.currentTimeMillis()+2*86400000L)!=0)throw new AssertionError("Day counter reset");
                ScooterProfiles.add(test,"Zweiter Scooter",true);test.edit().putString("device_address","02:00:00:00:02:02").commit();
                if(DistanceCounters.number(test,"tour_km")!=0||DistanceCounters.number(test,"daily_km")!=0)throw new AssertionError("Copied distances");
                boolean old=BmsMonitorService.running;BmsMonitorService.running=true;
                try{ScooterProfiles.switchForService(test,first);}finally{BmsMonitorService.running=old;}
                if(DistanceCounters.number(test,"tour_km")!=1.2||!test.getString("routine_start_title","").equals("Tour beginnt"))throw new AssertionError("Automatic profile restore");
                if(ScooterProfiles.knownBms(test).size()!=2)throw new AssertionError("Known BMS selection");
                ScooterProfiles.add(test,"Doppelte Adresse",false);test.edit().putString("device_address","02:00:00:00:02:01").commit();
                if(ScooterProfiles.knownBms(test).containsKey("02:00:00:00:02:01"))throw new AssertionError("Ambiguous identity allowed");
                test.edit().putString("daily_day",DistanceCounters.day(System.currentTimeMillis())).putString("journal_stats","[\"speed_chart\"]").commit();
                StorageFolders.validateProfiles(ScooterProfiles.export(test),test.getString(ScooterProfiles.ACTIVE,""));
                if(findDescription(activity.getWindow().getDecorView(),"Fahrtenbuch")==null)throw new AssertionError("Journal entry missing");
                long start=System.currentTimeMillis()-10000;TripRecorder recorder=new TripRecorder(getTargetContext(),start);
                android.location.Location one=new android.location.Location("gps");one.setLatitude(49);one.setLongitude(8);one.setAccuracy(3);one.setSpeed(3);one.setAltitude(100);one.setTime(start);
                recorder.add(one,80,48,-2,96,0,96,20,new double[]{25,30});
                android.location.Location two=new android.location.Location(one);two.setLatitude(49.001);two.setTime(start+1000);two.setSpeed(4);
                recorder.add(two,80,48,-2,96,.026,96,20,new double[]{25,30});
                TripRecorder.Summary summary=recorder.finish(start+2000,111,14.4,0,.026,96,20,25,30,2000,0);
                TripJournal.Ride found=null;for(TripJournal.Ride ride:TripJournal.list(getTargetContext(),prefs,7))if(ride.start==start)found=ride;
                if(found==null)throw new AssertionError("Saved ride not listed");TripJournal.loadPoints(found);
                if(found.points.size()!=2||found.moving!=2000||Math.abs(found.averagePower-96)>.01)throw new AssertionError("Journal statistics");
                summary.gpxFile.delete();summary.csvFile.delete();summary.metadataFile.delete();
                String version=activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName;
                if(!"1.6.15".equals(version))throw new AssertionError("Official version");
                int portraitMap=JournalUi.routeMapHeight(2400,3),landscapeMap=JournalUi.routeMapHeight(1080,3);
                if(portraitMap<=0||landscapeMap<=0||portraitMap>1080||landscapeMap>1080)throw new AssertionError("Route map must have a visible bounded height in both orientations");
            }catch(Exception e){throw new RuntimeException(e);}
        });test.edit().clear().commit();
    }
    private void averageCheck(Activity activity,SharedPreferences prefs)throws Throwable {
        java.util.Map<String,?> saved=prefs.getAll();Object savedTiles=member(activity,"boardTiles"),savedStatus=member(activity,"lastStatus");
        try{
            checked(()->{try{
                org.json.JSONArray portrait=CockpitBoard.standardDefaults(activity,"cockpit_board"),landscape=CockpitBoard.standardDefaults(activity,"cockpit_board_landscape");
                portrait.getJSONObject(0).put("caption","Mein Verbrauch").put("scale_max",47);portrait.getJSONObject(21).put("caption","Zusatzwert").put("scale_max",61);
                org.json.JSONArray synced=CockpitStyles.sync(portrait,landscape);java.util.Map<String,org.json.JSONObject> from=CockpitStyles.keyed(portrait),to=CockpitStyles.keyed(synced);
                for(int i=0;i<landscape.length();i++){org.json.JSONObject old=landscape.getJSONObject(i),next=synced.getJSONObject(i);for(String field:new String[]{"key","x","y","w","h","display","arrangement","gauge_sweep","gauge_rotation"})if(!old.optString(field).equals(next.optString(field)))throw new AssertionError("Style sync changed tile geometry: "+field);}
                if(!to.get("consumption_500m:0").getString("caption").equals("Mein Verbrauch")||to.get("consumption_500m:1").getInt("scale_max")!=61)throw new AssertionError("Duplicate consumption tiles were mixed during style sync");
                prefs.edit().putString("cockpit_board",portrait.toString()).putString("cockpit_board_landscape",synced.toString()).commit();
                String darkIcon=portrait.getJSONObject(11).getString("icon_color");CockpitTheme.apply(prefs,true,true);CockpitTheme.apply(prefs,false,true);
                if(!new org.json.JSONArray(prefs.getString("cockpit_board","")).getJSONObject(11).getString("icon_color").equals(darkIcon))throw new AssertionError("Theme switch lost supplied icon hue");
                org.json.JSONArray tiles=new org.json.JSONArray();
                tiles.put(CockpitBoard.position(CockpitLayout.tile("average").put("average_mode",2).put("average_id","speed-reset").put("caption","Schnitt ab Reset"),0,0,6,3));
                tiles.put(CockpitBoard.position(CockpitLayout.tile("consumption").put("average_mode",2).put("average_id","energy-reset").put("caption","Verbrauch ab Reset"),6,0,6,3));
                tiles.put(CockpitBoard.position(CockpitLayout.tile("average").put("average_mode",1).put("caption","Aktuelle Fahrt"),0,3,6,3));
                tiles.put(CockpitBoard.position(CockpitLayout.tile("consumption_500m").put("average_mode",0).put("average_window_m",500).put("caption","Letzte 500 m"),6,3,6,3));
                AverageTracker tracker=new AverageTracker();tracker.reset("speed-reset");tracker.reset("energy-reset");tracker.beginTrip();tracker.record(1000,200000,20,true);tracker.beginTrip();tracker.record(1000,100000,40,true);
                prefs.edit().putString(AverageMetrics.STATE,tracker.encode()).putString("cockpit_board",tiles.toString()).commit();
                java.lang.reflect.Field f=MainActivity.class.getDeclaredField("boardTiles");f.setAccessible(true);f.set(activity,tiles);invoke(activity,"rebuild",new Class[0],new Object[0]);
                invoke(activity,"renderStatus",new Class[]{Intent.class},new Object[]{new Intent().putExtra("trip_active",false)});
                if(!contains(activity.getWindow().getDecorView(),"24,0 km/h")||!contains(activity.getWindow().getDecorView(),"36,0 km/h")||!contains(activity.getWindow().getDecorView(),"30,0 Wh/km")||!contains(activity.getWindow().getDecorView(),"40,0 Wh/km"))throw new AssertionError("Average scopes rendered incorrectly after a ride boundary");
                View speed=findDescription(activity.getWindow().getDecorView(),"Durchschnittsgeschwindigkeit ab Reset · zurücksetzen");if(speed==null||!speed.performClick())throw new AssertionError("Average speed reset tile not clickable");
                android.app.AlertDialog dialog=(android.app.AlertDialog)member(activity,"tourDialog");dialog.getButton(-2).performClick();
            }catch(Exception e){throw new RuntimeException(e);}});
            waitForIdleSync();
            checked(()->{try{
                if(!contains(activity.getWindow().getDecorView(),"24,0 km/h"))throw new AssertionError("Cancel changed average counter");
                findDescription(activity.getWindow().getDecorView(),"Durchschnittsgeschwindigkeit ab Reset · zurücksetzen").performClick();((android.app.AlertDialog)member(activity,"tourDialog")).getButton(-1).performClick();
            }catch(Exception e){throw new RuntimeException(e);}});
            waitForIdleSync();
            checked(()->{try{
                if(contains(activity.getWindow().getDecorView(),"24,0 km/h")||!contains(activity.getWindow().getDecorView(),"30,0 Wh/km")||!contains(activity.getWindow().getDecorView(),"36,0 km/h"))throw new AssertionError("Speed reset affected another scope/counter");
                AverageTracker persisted=AverageTracker.decode(prefs.getString(AverageMetrics.STATE,""));if(!Double.isNaN(persisted.reading(2,500,"speed-reset").speedKmh())||Math.abs(persisted.reading(2,500,"energy-reset").whPerKm()-30)>.001)throw new AssertionError("Reset persistence lost independent energy counter");
                StorageFolders.validateProfiles(ScooterProfiles.export(prefs),prefs.getString(ScooterProfiles.ACTIVE,""));
                invoke(activity,"editLayout",new Class[0],new Object[0]);invoke(activity,"editBoardTile",new Class[]{int.class},new Object[]{0});android.app.AlertDialog dialog=(android.app.AlertDialog)member(activity,"tileDialog");
                android.widget.Spinner scope=spinnerAfterLabel(dialog.getWindow().getDecorView(),"Durchschnittsbereich");if(scope.getCount()!=3||scope.getSelectedItemPosition()!=2)throw new AssertionError("Average scope editor missing choices");
                scope.setSelection(0);inputAfterLabel(dialog.getWindow().getDecorView(),"Strecke x in Metern (1–100000)").setText("1250");clickText(dialog.getWindow().getDecorView(),"Übernehmen");
                CockpitBoard edited=(CockpitBoard)findBoard(activity.getWindow().getDecorView());if(edited.tiles.getJSONObject(0).getInt("average_mode")!=0||edited.tiles.getJSONObject(0).getInt("average_window_m")!=1250)throw new AssertionError("Average speed scope/distance not applied");
                clickText(activity.getWindow().getDecorView(),"Speichern");
            }catch(Exception e){throw new RuntimeException(e);}});
            waitForIdleSync();screenshot("averages-dark.png");
        }finally{checked(()->{SharedPreferences.Editor e=prefs.edit().clear();for(java.util.Map.Entry<String,?> entry:saved.entrySet()){Object value=entry.getValue();String key=entry.getKey();if(value instanceof String)e.putString(key,(String)value);else if(value instanceof Boolean)e.putBoolean(key,(Boolean)value);else if(value instanceof Long)e.putLong(key,(Long)value);else if(value instanceof Integer)e.putInt(key,(Integer)value);}e.commit();try{java.lang.reflect.Field f=MainActivity.class.getDeclaredField("boardTiles");f.setAccessible(true);f.set(activity,savedTiles);f=MainActivity.class.getDeclaredField("lastStatus");f.setAccessible(true);f.set(activity,savedStatus);invoke(activity,"rebuild",new Class[0],new Object[0]);}catch(Exception ex){throw new RuntimeException(ex);}});}
    }
    private void designCheck(Activity activity,SharedPreferences prefs)throws Throwable {
        java.util.Map<String,?> saved=prefs.getAll();Object savedTiles=member(activity,"boardTiles");
        try{
            checked(()->{try{
                if(!"pause".equals(CockpitSymbols.family("trip_end")))throw new AssertionError("Trip action tile must use the pause symbol");
                for(String key:CockpitLayout.KEYS){Bitmap b=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888);CockpitSymbols.draw(new android.graphics.Canvas(b),key,0,0,48,0xffff9800);int count=0;for(int y=0;y<48;y++)for(int x=0;x<48;x++)if(android.graphics.Color.alpha(b.getPixel(x,y))>0)count++;b.recycle();if(count<40)throw new AssertionError("Missing icon: "+key);}
                for(int mode=0;mode<4;mode++){org.json.JSONObject t=new org.json.JSONObject().put("key","tour").put("heading_mode",mode);if(CockpitSymbols.icon(t)!=(mode==0||mode==2)||CockpitSymbols.title(t)!=(mode==1||mode==2))throw new AssertionError("Heading choice");}
                org.json.JSONArray tiles=new org.json.JSONArray(savedTiles.toString());tiles.put(CockpitBoard.position(CockpitLayout.tile("tour"),0,40,6,2));prefs.edit().putString("cockpit_board",tiles.toString()).putString("tour_km","38.2").putString("daily_km","12.6").commit();
                String before=tiles.getJSONObject(1).toString();CockpitTheme.apply(prefs,true,false);if(!new org.json.JSONArray(prefs.getString("cockpit_board","")).getJSONObject(1).toString().equals(before))throw new AssertionError("Preset changed custom tile without permission");
                CockpitTheme.apply(prefs,true,true);org.json.JSONArray light=new org.json.JSONArray(prefs.getString("cockpit_board",""));if(!light.getJSONObject(0).getString("background").equals("#00000000")||!light.getJSONObject(0).getString("text").equals("#172B40"))throw new AssertionError("Light transparent gauge");
                java.lang.reflect.Field f=MainActivity.class.getDeclaredField("boardTiles");f.setAccessible(true);f.set(activity,light);invoke(activity,"rebuild",new Class[0],new Object[0]);
                String total=prefs.getString("total_km","0"),daily=prefs.getString("daily_km","0");View tour=findDescription(activity.getWindow().getDecorView(),"Tourenzähler zurücksetzen");if(tour==null||!tour.performClick())throw new AssertionError("Tour tile not clickable");
            }catch(Exception e){throw new RuntimeException(e);}});
            waitForIdleSync();
            android.view.accessibility.AccessibilityNodeInfo active=getUiAutomation().getRootInActiveWindow();if(active==null||active.findAccessibilityNodeInfosByText("Tourenzähler zurücksetzen?").isEmpty())throw new AssertionError("Tour confirmation missing");
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);waitForIdleSync();
            String totalBeforeReset=prefs.getString("total_km","0"),dailyBeforeReset=prefs.getString("daily_km","0");
            checked(()->{if(!prefs.getString("tour_km","").equals("38.2"))throw new AssertionError("Cancel reset changed counter");findDescription(activity.getWindow().getDecorView(),"Tourenzähler zurücksetzen").performClick();((android.app.AlertDialog)member(activity,"tourDialog")).getButton(-1).performClick();});
            waitForIdleSync();
            checked(()->{if(DistanceCounters.number(prefs,"tour_km")!=0||!totalBeforeReset.equals(prefs.getString("total_km","0"))||!dailyBeforeReset.equals(prefs.getString("daily_km","0")))throw new AssertionError("Tour reset changed other counters");systemInsetsCheck(activity);});statusBarCheck(activity,prefs);screenshot("design-light.png");
            checked(()->{try{CockpitTheme.apply(prefs,false,true);java.lang.reflect.Field f=MainActivity.class.getDeclaredField("boardTiles");f.setAccessible(true);f.set(activity,CockpitBoard.load(prefs));invoke(activity,"rebuild",new Class[0],new Object[0]);View journal=findDescription(activity.getWindow().getDecorView(),"Fahrtenbuch"),settings=findDescription(activity.getWindow().getDecorView(),"Einstellungen öffnen");if(journal==null||settings==null||journal.getParent()!=settings.getParent())throw new AssertionError("Header actions not in same row");StorageFolders.validateValues(StorageFolders.install(getTargetContext()).snapshot().getJSONObject("settings"),false);}catch(Exception e){throw new RuntimeException(e);}});waitForIdleSync();statusBarCheck(activity,prefs);screenshot("design-dark.png");
        }finally{checked(()->{SharedPreferences.Editor e=prefs.edit().clear();for(java.util.Map.Entry<String,?> entry:saved.entrySet()){Object value=entry.getValue();String key=entry.getKey();if(value instanceof String)e.putString(key,(String)value);else if(value instanceof Boolean)e.putBoolean(key,(Boolean)value);else if(value instanceof Long)e.putLong(key,(Long)value);else if(value instanceof Integer)e.putInt(key,(Integer)value);}e.commit();try{java.lang.reflect.Field f=MainActivity.class.getDeclaredField("boardTiles");f.setAccessible(true);f.set(activity,savedTiles);invoke(activity,"rebuild",new Class[0],new Object[0]);}catch(Exception ex){throw new RuntimeException(ex);}});}
    }
    private static View findTag(View v,String tag){if(tag.equals(v.getTag()))return v;if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++){View found=findTag(((ViewGroup)v).getChildAt(i),tag);if(found!=null)return found;}return null;}
    private static View findDescription(View v,String text){if(v.getContentDescription()!=null&&text.contentEquals(v.getContentDescription()))return v;if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++){View found=findDescription(((ViewGroup)v).getChildAt(i),text);if(found!=null)return found;}return null;}
    private static void invoke(Object target,String name,Class[] types,Object[] args){try{Method m=target.getClass().getDeclaredMethod(name,types);m.setAccessible(true);m.invoke(target,args);}catch(Exception e){throw new RuntimeException(e);}}
    private static void findSliders(View view,java.util.List<android.widget.SeekBar> result){if(view instanceof android.widget.SeekBar)result.add((android.widget.SeekBar)view);if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)findSliders(((ViewGroup)view).getChildAt(i),result);}
    private static android.widget.ScrollView findScrollView(View v){if(v instanceof android.widget.ScrollView)return (android.widget.ScrollView)v;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){android.widget.ScrollView found=findScrollView(g.getChildAt(i));if(found!=null)return found;}}return null;}
    private static androidx.core.widget.NestedScrollView findLog(View v){if(v instanceof androidx.core.widget.NestedScrollView)return (androidx.core.widget.NestedScrollView)v;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){androidx.core.widget.NestedScrollView found=findLog(g.getChildAt(i));if(found!=null)return found;}}return null;}
    private static View findBoard(View view){if(view instanceof CockpitBoard)return view;if(view instanceof ViewGroup){ViewGroup g=(ViewGroup)view;for(int i=0;i<g.getChildCount();i++){View found=findBoard(g.getChildAt(i));if(found!=null)return found;}}return null;}
    private static boolean clickText(View view,String text){if(view instanceof TextView && text.contentEquals(((TextView)view).getText()))return view.performClick();if(view instanceof ViewGroup){ViewGroup g=(ViewGroup)view;for(int i=0;i<g.getChildCount();i++)if(clickText(g.getChildAt(i),text))return true;}return false;}
    private static boolean contains(View view,String text){if(view instanceof TextView && text.contentEquals(((TextView)view).getText()))return true;if(view instanceof ViewGroup){ViewGroup g=(ViewGroup)view;for(int i=0;i<g.getChildCount();i++)if(contains(g.getChildAt(i),text))return true;}return false;}
    private void screenshot(String name)throws Exception {
        // Wait only for the compositor after the UI thread has become idle.
        Thread.sleep(300);
        Bitmap bitmap=getUiAutomation().takeScreenshot();
        File dir=new File(getTargetContext().getExternalFilesDir(null),"screenshots");dir.mkdirs();
        try(FileOutputStream out=new FileOutputStream(new File(dir,name))){bitmap.compress(Bitmap.CompressFormat.PNG,100,out);}bitmap.recycle();
    }
}




