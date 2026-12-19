package studio.earth.filament;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.location.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class GodotEarthActivity extends org.godotengine.godot.GodotActivity {
    FrameLayout root;android.view.View surface;TextView status;EarthState state;EarthBridge bridge; volatile EarthState renderState; volatile int displayFrames; volatile boolean captureWanted; volatile double freeze; boolean benchmark;
    final Handler ui=new Handler(Looper.getMainLooper());boolean resumed,still,reading;long flightStart;
    long deadline,window;int frames;double lastX,lastY,span,angle;int fingers;
    LocationListener locator;
    private static final String LANGUAGE_PREFS="app_settings", LANGUAGE_KEY="language";
    private static final String[] LANGUAGE_TAGS={"","zh","en","ja","de","fr","es"};
    @Override protected void attachBaseContext(Context base){super.attachBaseContext(languageContext(base));}
    private static Context languageContext(Context base){
        String tag=base.getSharedPreferences(LANGUAGE_PREFS,Context.MODE_PRIVATE).getString(LANGUAGE_KEY,"");
        if(tag.isEmpty()){Locale systemLocale=base.getResources().getConfiguration().getLocales().get(0);Locale.setDefault(systemLocale);return base;}
        Locale locale=Locale.forLanguageTag(tag);Locale.setDefault(locale);
        android.content.res.Configuration config=new android.content.res.Configuration(base.getResources().getConfiguration());
        config.setLocale(locale);return base.createConfigurationContext(config);
    }
    private String[] sections(){return new String[]{getString(R.string.ew_graphics),getString(R.string.ew_clouds),getString(R.string.ew_water),getString(R.string.ew_view_and_controls),getString(R.string.ew_wallpaper),languageLabel(),getString(R.string.ew_other),getString(R.string.ew_data_and_licenses)};}
    private static final int[][] SECTION_OPTIONS={{19,5,6},{0,1,2,3},{17,16,18},{4,9,20,14},{12,11,10,15},{},{7,8},{13}};
    private int languageIndex(){String tag=getSharedPreferences(LANGUAGE_PREFS,MODE_PRIVATE).getString(LANGUAGE_KEY,"");for(int i=1;i<LANGUAGE_TAGS.length;i++)if(LANGUAGE_TAGS[i].equals(tag))return i;return 0;}
    private String languageLabel(){return getString(R.string.ew_language_label,getResources().getStringArray(R.array.ew_language_choices)[languageIndex()]);}
    private Button settingsButton,orbitButton,moonButton,peakButton;
    private TextView stickView;
    private AlertDialog settingsMenu;
    private void applyLanguageNow(){
        String tag=getSharedPreferences(LANGUAGE_PREFS,MODE_PRIVATE).getString(LANGUAGE_KEY,"");
        Locale locale=tag.isEmpty()?android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0):Locale.forLanguageTag(tag);
        Locale.setDefault(locale);
        android.content.res.Configuration config=new android.content.res.Configuration(getResources().getConfiguration());
        config.setLocale(locale);getResources().updateConfiguration(config,getResources().getDisplayMetrics());
        getBaseContext().getResources().updateConfiguration(config,getBaseContext().getResources().getDisplayMetrics());
        if(settingsButton!=null)settingsButton.setText(getString(R.string.ew_settings));
        if(orbitButton!=null)orbitButton.setText(getString(R.string.ew_orbit));
        if(moonButton!=null)moonButton.setText(getString(R.string.ew_moon));
        if(peakButton!=null)peakButton.setText(getString(R.string.ew_everest));
        if(stickView!=null)stickView.setContentDescription(getString(R.string.ew_camera_joystick));
        if(visibleOptions!=null)visibleOptions.notifyDataSetChanged();
    }
    private void chooseLanguage(){
        String[] choices=getResources().getStringArray(R.array.ew_language_choices);
        new AlertDialog.Builder(this).setTitle(getString(R.string.ew_language_title)).setSingleChoiceItems(choices,languageIndex(),(dialog,index)->{
            getSharedPreferences(LANGUAGE_PREFS,MODE_PRIVATE).edit().putString(LANGUAGE_KEY,LANGUAGE_TAGS[index]).apply();
            applyLanguageNow();dialog.dismiss();
            if(settingsMenu!=null&&settingsMenu.isShowing())settingsMenu.dismiss();
            settings();
        }).setNegativeButton(getString(R.string.ew_cancel),null).show().setCanceledOnTouchOutside(true);
    }
    private android.widget.BaseAdapter visibleOptions;
    boolean benchmarkLegacyDepth;
    @Override public void onCreate(Bundle b){
        stagedEco=b==null?null:b.getString("stagedEco");state=EarthState.preview(this);configureBenchmark();renderState=state.renderCopy();super.onCreate(b);getWindow().getDecorView().setSystemUiVisibility(5894);
        if(android.os.Build.VERSION.SDK_INT>=33){
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::onBackPressed);
        }
        root=new FrameLayout(this);addContentView(root,new FrameLayout.LayoutParams(-1,-1));
        surface=new android.view.View(this);root.addView(surface);safeControls();surface.setOnTouchListener(this::touch);
        status=new TextView(this);status.setTextColor(-1);status.setShadowLayer(3,1,1,Color.BLACK);place(status,-2,-2,Gravity.TOP|Gravity.LEFT,12,14);
        settingsButton=button(getString(R.string.ew_settings),this::settings);place(settingsButton,82,42,Gravity.TOP|Gravity.RIGHT,12,12);
        LinearLayout presets=new LinearLayout(this);
        orbitButton=button(getString(R.string.ew_orbit),()->{if(!still){flightStart=0;state.resetOrbit();}});
        moonButton=button(getString(R.string.ew_moon),this::showMoon);
        peakButton=button(getString(R.string.ew_everest),this::beginFlight);
        for(Button preset:new Button[]{orbitButton,moonButton,peakButton}){
            LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(dp(66),dp(32));size.rightMargin=dp(4);presets.addView(preset,size);
        }
        place(presets,-2,-2,Gravity.LEFT|Gravity.TOP,10,56);
        Button up=button("▲",()->{}),down=button("▼",()->{});place(up,46,40,Gravity.BOTTOM|Gravity.RIGHT,112,64);place(down,46,40,Gravity.BOTTOM|Gravity.RIGHT,112,18);
        hold(up,1);hold(down,-1);
        stickView=new TextView(this);stickView.setText("●");stickView.setGravity(Gravity.CENTER);stickView.setTextSize(29);stickView.setTextColor(0xffddf8ff);stickView.setBackground(bg(0xb6394d5c,60));
        place(stickView,88,88,Gravity.BOTTOM|Gravity.RIGHT,14,14);stickView.setContentDescription(getString(R.string.ew_camera_joystick));
        stickView.setOnTouchListener(new android.view.View.OnTouchListener(){double x,y;boolean active;long lastTick;
            final Choreographer.FrameCallback step=new Choreographer.FrameCallback(){public void doFrame(long tick){if(!active||!resumed||state.locked||still)return;double len=Math.hypot(x,y);
                double elapsed=Math.min(.05,Math.max(0,(tick-lastTick)*1e-9));lastTick=tick;
                if(len>.12){double rate=Math.min(1,(len-.12)/.88)*Math.toRadians(90)*elapsed/len;flightStart=0;state.turn(x*rate,y*rate,false);}
                Choreographer.getInstance().postFrameCallback(this);}};
            public boolean onTouch(android.view.View v,MotionEvent e){x=EarthState.clamp(2*e.getX()/v.getWidth()-1,-1,1);y=EarthState.clamp(2*e.getY()/v.getHeight()-1,-1,1);
                if(e.getActionMasked()==0){active=true;lastTick=System.nanoTime();Choreographer.getInstance().postFrameCallback(step);}if(e.getActionMasked()==1||e.getActionMasked()==3){active=false;Choreographer.getInstance().removeFrameCallback(step);}return true;}});
    }
    void safeControls(){
        root.setOnApplyWindowInsetsListener((view,insets)->{
            int top=insets.getStableInsetTop(),bottom=insets.getStableInsetBottom();
            if(android.os.Build.VERSION.SDK_INT>=28&&insets.getDisplayCutout()!=null)
                top=Math.max(top,insets.getDisplayCutout().getSafeInsetTop());
            root.setPadding(0,top,0,bottom);return insets;
        });
        root.requestApplyInsets();
    }
    int dp(int n){return n<0?n:Math.round(getResources().getDisplayMetrics().density*n);}
    void place(android.view.View v,int w,int h,int gravity,int x,int y){FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(dp(w),dp(h),gravity);p.setMargins(dp(x),dp(y),dp(x),dp(y));root.addView(v,p);}
    GradientDrawable bg(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    Button button(String text,Runnable action){Button b=new Button(this);b.setAllCaps(false);b.setText(text);b.setTextColor(-1);b.setPadding(0,0,0,0);b.setBackground(bg(0xbb263d49,22));b.setOnClickListener(v->action.run());return b;}
    void zoom(double factor){if(!state.locked&&!still){flightStart=0;state.zoom(factor);}}
    void hold(Button b,int dir){b.setOnTouchListener(new android.view.View.OnTouchListener(){final Runnable go=new Runnable(){public void run(){zoom(Math.exp(dir*.08));ui.postDelayed(this,100);}};
        public boolean onTouch(android.view.View v,MotionEvent e){if(e.getActionMasked()==0)go.run();else if(e.getActionMasked()==1||e.getActionMasked()==3)ui.removeCallbacks(go);return true;}});}
    boolean touch(android.view.View v,MotionEvent e){
        if(state.locked||still)return true;int count=e.getPointerCount(),action=e.getActionMasked();
        if(action==MotionEvent.ACTION_POINTER_UP||action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){fingers=0;return true;}
        double x=e.getX(),y=e.getY(),dist=0,theta=0;
        if(count>=2){double dx=e.getX(1)-x,dy=e.getY(1)-y;x+=dx*.5;y+=dy*.5;dist=Math.hypot(dx,dy);theta=Math.atan2(dy,dx);}
        if(action==MotionEvent.ACTION_MOVE&&fingers==count){
            double dx=x-lastX,dy=y-lastY;
            flightStart=0;if(count==1){state.turn(dx,dy,true);}
            else {state.pan(dx,dy,v.getHeight());if(dist>8&&span>8)zoom(span/dist);state.roll-=Math.IEEEremainder(theta-angle,2*Math.PI);}
        }lastX=x;lastY=y;span=dist;angle=theta;fingers=count;return true;
    }
    final Choreographer.FrameCallback frame=new Choreographer.FrameCallback(){public void doFrame(long frameTimeNanos){
        if(!resumed)return;
        if(flightStart>0)flight();
        renderState=state.renderCopy();
        if(still&&!reading&&SystemClock.elapsedRealtime()>deadline)stopStill(getString(R.string.ew_terrain_is_still_loading_wallpaper_unchanged));
        long now=SystemClock.elapsedRealtime();
        if(now-window>=600){double fps=1000.0*(displayFrames-frames)/Math.max(1,now-window);frames=displayFrames;window=now;
            status.setText((bridge!=null&&bridge.loaded?(state.fps?String.format(Locale.ROOT,"%.0f FPS   ",fps):"")+(state.moonView?getString(R.string.ew_lunar_altitude):"")+(state.km<1?(state.km<.0005?getString(R.string.ew_surface):Math.round(state.km*1000)+" m"):String.format(Locale.ROOT,"%.1f km",state.km)):getString(R.string.ew_loading))+(still?getString(R.string.ew_setting_wallpaper_status):""));}
        Choreographer.getInstance().postFrameCallback(this);
    }};

    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    void stopStill(String s){freeze=0;captureWanted=false;still=reading=false;if(!isDestroyed())toast(s);}
    void capture(){
        if(still)return;
        if(bridge==null||!bridge.loaded){
            toast(getString(R.string.ew_wait_for_earth_to_appear));return;
        }
        flightStart=0;
        freeze=System.currentTimeMillis()/1000.;still=true;captureWanted=true;
        deadline=SystemClock.elapsedRealtime()+230000;toast(getString(R.string.ew_preparing_current_view));
    }
    static final int PICK_ECO=7214;
    String stagedEco;
    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);out.putString("stagedEco",stagedEco);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==PICK_ECO && stagedEco!=null){
            Bundle args=new Bundle();args.putString("seed",stagedEco);
            if(result==RESULT_OK)Wallpapers.call(this,"ecoApply",args);
            else{
                // Give the OEM picker time to publish the newly selected component.
                ui.postDelayed(()->Wallpapers.call(getApplicationContext(),"ecoPickerClosed",args),1800);
            }
            stagedEco=null;
        }
    }
    void setPeriodicFromPreview(int minutes){
        // Copy only the Godot surface. Controls and dialogs belong to the Android window.
        SurfaceView view=getGodot().getRenderView().getView();
        if(view.getWidth()<1||view.getHeight()<1||!view.getHolder().getSurface().isValid()){
            toast(getString(R.string.ew_earth_is_still_loading));return;
        }
        Bitmap image=Bitmap.createBitmap(view.getWidth(),view.getHeight(),Bitmap.Config.ARGB_8888);
        String saved=state.json();
        still=reading=true;
        try{
            PixelCopy.request(view,image,result->{
                if(result!=PixelCopy.SUCCESS){
                    image.recycle();stopStill(getString(R.string.ew_could_not_capture_view_try_again));return;
                }
                long generatedAt=System.currentTimeMillis();
                new Thread(()->{
                    try{
                        Bundle frame=EcoFrames.write(this,image,saved,generatedAt);
                        frame.putInt(EcoFrames.INTERVAL_MINUTES,minutes);
                        Wallpapers.call(this,"ecoStage",frame);
                        ui.post(()->{
                            still=reading=false;
                            if(isDestroyed()||isFinishing())return;
                            stagedEco=frame.getString("file");
                            if(EcoFrames.selected(this)){
                                Bundle b=new Bundle();b.putString("seed",stagedEco);
                                Wallpapers.call(this,"ecoApply",b);stagedEco=null;
                                toast(getString(R.string.ew_live_wallpaper_set_refresh_interval_is)+minutes+getString(R.string.ew_min));
                                return;
                            }
                            Intent choose=new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
                            choose.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,new ComponentName(this,EcoWallpaper.class));
                            try{startActivityForResult(choose,PICK_ECO);}
                            catch(ActivityNotFoundException e){Bundle b=new Bundle();b.putString("seed",stagedEco);Wallpapers.call(this,"ecoCancel",b);stagedEco=null;toast(getString(R.string.ew_could_not_open_wallpaper_preview));}
                        });
                    }catch(Exception e){ui.post(()->stopStill(getString(R.string.ew_could_not_save_wallpaper_preview)));}
                    finally{image.recycle();}
                },"Publish current Earth frame").start();
            },ui);
        }catch(IllegalArgumentException e){
            image.recycle();stopStill(getString(R.string.ew_view_closed_try_again));
        }
    }
    void showMoon(){
        if(still)return;
        flightStart=0;
        state.viewMoon(System.currentTimeMillis()/1000.);
    }
    void beginFlight(){
        if(still)return;
        if(state.materialLevel==2){toast(getString(R.string.ew_everest_requires_medium_or_high_graphics));return;}
        if(state.moonView)state.resetOrbit();
        state.peak=true;state.night=false;state.roll=0;
        flightStart=SystemClock.elapsedRealtime();flight();
    }
    void flight(){
        double t=Math.min(1,(SystemClock.elapsedRealtime()-flightStart)/9000.);
        double eased=t*t*(3-2*t),approach=EarthState.clamp((t-.48)/.52,0,1);approach=approach*approach*(3-2*approach);
        state.aimLongitude(86.925,System.currentTimeMillis()/1000.);
        state.setAltitude(12400*Math.pow(14./12400,eased));
        state.lat=27.988-.17*EarthState.clamp((180-state.km)/164,0,1);
        double tilt=(1+80*approach)*EarthState.RAD,heading=37*approach*EarthState.RAD;
        state.yaw=-Math.atan2(Math.sin(tilt)*Math.sin(heading),Math.cos(tilt));
        state.pitch=Math.asin(Math.sin(tilt)*Math.cos(heading));
        // Keep local vertical upright as the flight changes heading.
        state.roll=Math.atan2(-Math.sin(state.yaw),Math.cos(state.yaw)*Math.sin(state.pitch));
        if(t>=1)flightStart=0;
    }
    void settings(){
        if(still&&!reading){new AlertDialog.Builder(this).setMessage(getString(R.string.ew_preparing_wallpaper)).setPositiveButton(getString(R.string.ew_cancel_capture),(d,i)->stopStill(getString(R.string.ew_capture_canceled))).setNegativeButton(getString(R.string.ew_wait),null).show();return;}
        AlertDialog menu=new AlertDialog.Builder(this).setTitle(getString(R.string.ew_earth_settings)).setItems(sections(),null).show();settingsMenu=menu;
        menu.setCanceledOnTouchOutside(true);
        menu.getListView().setOnItemClickListener((parent,view,position,id)->{if(position==5)chooseLanguage();else showSection(position);});
    }

    String[] optionLabels(Bundle settings){
        return new String[]{(state.clouds?"✓ ":"")+getString(R.string.ew_satellite_clouds),(state.volume?"✓ ":"")+getString(R.string.ew_low_altitude_volumetric_clouds),getString(R.string.ew_cloud_quality_prefix)+getResources().getStringArray(R.array.ew_cloud_levels)[state.selectedCloudQuality().ordinal()],(state.shadows?"✓ ":"")+getString(R.string.ew_cloud_shadows),
            getString(R.string.ew_camera_prefix)+(!state.locked?getString(R.string.ew_free):state.follow?(state.moonView?getString(R.string.ew_follow_moon):getString(R.string.ew_follow_earth)):getString(R.string.ew_fixed_in_space)),(state.automatic?"✓ ":"")+getString(R.string.ew_automatic_quality),(state.fps?"✓ ":"")+getString(R.string.ew_show_frame_rate),
            (state.location?"✓ ":"")+getString(R.string.ew_show_location_marker),(state.weatherOn?"✓ ":"")+getString(R.string.ew_show_local_weather),getString(R.string.ew_reset_orbit),getString(R.string.ew_set_live_wallpaper),getString(R.string.ew_set_static_wallpaper),getString(R.string.ew_set_scheduled_wallpaper_recommended),getString(R.string.ew_data_and_licenses),getString(R.string.ew_fly_to_everest),
            (settings.getBoolean("timestamp")?"✓ ":"")+getString(R.string.ew_debug_show_scheduled_wallpaper_timestamp),getString(R.string.ew_water_quality_prefix)+getResources().getStringArray(R.array.ew_water_levels)[state.waterLevel()],
            (state.waterEffects?"✓ ":"")+getString(R.string.ew_water_effects),getString(R.string.ew_underwater_caustics_prefix)+getResources().getStringArray(R.array.ew_caustic_levels)[state.causticLevel()],
            getString(R.string.ew_graphics_prefix)+getResources().getStringArray(R.array.ew_material_levels)[state.materialLevel],getString(R.string.ew_switch_to_moon)};
    }

    void showSection(int section){
        int[] options=SECTION_OPTIONS[section];
        Bundle refresh=Wallpapers.call(this,"status",null);
        BaseAdapter adapter=new BaseAdapter(){
            String[] labels=optionLabels(refresh);
            @Override public void notifyDataSetChanged(){
                labels=optionLabels(refresh);
                super.notifyDataSetChanged();
            }
            public int getCount(){return options.length;}
            public String getItem(int position){return labels[options[position]];}
            public long getItemId(int position){return options[position];}
            public boolean areAllItemsEnabled(){return false;}
            public boolean isEnabled(int position){
                int option=options[position];
                if(option>=1&&option<=3)return state.clouds;
                if(option==16||option==18)return state.waterEffects;
                return option!=14||state.materialLevel!=2;
            }
            public View getView(int position,View recycled,ViewGroup parent){
                TextView row=recycled instanceof TextView?(TextView)recycled:new TextView(GodotEarthActivity.this);
                row.setEnabled(isEnabled(position));
                row.setText(getItem(position));
                row.setTextSize(16);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setTextColor(row.isEnabled()?0xfff1f3f4:0xff85898d);
                row.setPadding(dp(24),dp(10),dp(20),dp(10));
                row.setMinHeight(dp(48));
                return row;
            }
        };
        AlertDialog panel=new AlertDialog.Builder(this).setTitle(sections()[section]).setAdapter(adapter,null).show();
        panel.setCanceledOnTouchOutside(true);
        visibleOptions=adapter;
        panel.setOnDismissListener(dialog->{if(visibleOptions==adapter)visibleOptions=null;});
        panel.getListView().setOnItemClickListener((parent,item,rowIndex,id)->{
            if(!adapter.isEnabled(rowIndex))return;
            if(still){toast(getString(R.string.ew_setting_wallpaper));return;}
            switch(options[rowIndex]){
            case 0:state.clouds=!state.clouds;break;
            case 1:state.volume=!state.volume;break;
            case 2:
                String[] levels=getResources().getStringArray(R.array.ew_cloud_levels);
                choose(getString(R.string.ew_cloud_quality),levels,state.selectedCloudQuality().ordinal(),index->state.cloudQuality=index);return;
            case 3:state.shadows=!state.shadows;break;
            case 4:
                choose(getString(R.string.ew_camera),new String[]{getString(R.string.ew_free_movement),getString(R.string.ew_fixed_in_space),state.moonView?getString(R.string.ew_follow_moon):getString(R.string.ew_follow_earth)},!state.locked?0:state.follow?2:1,mode->{
                    flightStart=0;state.follow(mode==2);state.locked=mode!=0;
                });return;
            case 5:state.automatic=!state.automatic;break;
            case 6:state.fps=!state.fps;break;
            case 7:if(state.location){state.location=false;state.weatherOn=false;}else locate();break;
            case 8:if(state.weatherOn){state.weatherOn=false;}else{state.weatherOn=true;if(!state.location)locate();else weather();}break;
            case 9:flightStart=0;state.resetOrbit();break;
            case 10:
                new AlertDialog.Builder(this)
                    .setMessage(getString(R.string.ew_this_option_requires_a_powerful_phone_and_may_reduce_frame_rate))
                    .setPositiveButton("ok",(dialog,which)->{
                        Bundle b=new Bundle();b.putString("view",state.json());Wallpapers.call(this,"saveLive",b);
                        Intent intent=new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
                        intent.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,new ComponentName(this,LiveEarth.class));
                        startActivity(intent);
                    })
                    .setNegativeButton("cancel",null).show().setCanceledOnTouchOutside(true);return;
            case 11:capture();return;
            case 12:showPeriodicSetup();return;
            case 13:licenses();return;
            case 14:beginFlight();break;
            case 20:showMoon();return;
            case 15:
                boolean enabled=!refresh.getBoolean("timestamp");
                Bundle option=new Bundle();option.putBoolean("enabled",enabled);
                Wallpapers.call(this,"timestamp",option);refresh.putBoolean("timestamp",enabled);
                toast(getString(R.string.ew_applies_to_the_next_scheduled_wallpaper));break;
            case 16:choose(getString(R.string.ew_water_quality),getResources().getStringArray(R.array.ew_water_levels),state.waterLevel(),index->state.waterQuality=index);return;
            case 17:state.waterEffects=!state.waterEffects;break;
            case 18:choose(getString(R.string.ew_underwater_caustics),getResources().getStringArray(R.array.ew_caustic_levels),state.causticLevel(),index->state.caustics=index);return;
            case 19:choose(getString(R.string.ew_graphics_terrain_and_textures),getResources().getStringArray(R.array.ew_material_choices),state.materialLevel,index->{
                flightStart=0;state.setMaterialLevel(index);
            });return;
            }
            state.save(this);
            adapter.notifyDataSetChanged();
        });
    }

    void showPeriodicSetup(){
        EditText input=new EditText(this);
        input.setSingleLine();
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        Bundle settings=Wallpapers.call(this,"status",null);
        input.setText(String.valueOf(settings.getInt(EcoFrames.INTERVAL_MINUTES,EcoFrames.DEFAULT_INTERVAL_MINUTES)));
        input.setSelectAllOnFocus(true);
        FrameLayout field=new FrameLayout(this);
        field.setPadding(dp(24),0,dp(24),0);
        field.addView(input,new FrameLayout.LayoutParams(-1,-2));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(getString(R.string.ew_refresh_interval_minutes))
                .setView(field).setNegativeButton(getString(R.string.ew_cancel),null).setPositiveButton(getString(R.string.ew_continue),null).create();
        input.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            int minutes;
            try{minutes=Integer.parseInt(input.getText().toString().trim());}
            catch(NumberFormatException e){minutes=0;}
            if(minutes<1){input.setError(getString(R.string.ew_enter_a_positive_whole_number_of_minutes));return;}
            if(bridge==null||!bridge.previewAvailable){toast(getString(R.string.ew_wait_for_earth_to_appear));return;}
            dialog.dismiss();
            setPeriodicFromPreview(minutes);
        });
    }

    void choose(String title,String[] labels,int selected,java.util.function.IntConsumer apply){
        new AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(labels,selected,(dialog,index)->{
                apply.accept(index);
                state.save(this);
                if(visibleOptions!=null)visibleOptions.notifyDataSetChanged();
            }).show().setCanceledOnTouchOutside(true);
    }
    void licenses(){try{StringBuilder text=new StringBuilder();for(String f:getAssets().list("licenses"))text.append(new String(EarthImages.bytes(getAssets().open("licenses/"+f)),StandardCharsets.UTF_8)).append("\n\n");
        new AlertDialog.Builder(this).setTitle(getString(R.string.ew_data_and_licenses)).setMessage(text).setPositiveButton(getString(R.string.ew_close),null).show();}catch(Exception e){toast(e.toString());}}
    void weather(){
        EarthState sample=EarthState.read(state.json());
        new Thread(()->{
            try{
                WeatherLabel.refresh(this,sample);
                ui.post(()->{
                    if(state.location&&state.weatherOn&&state.myLat==sample.myLat&&state.myLon==sample.myLon){
                        state.copyWeather(sample);state.save(this);toast(getString(R.string.ew_weather_updated));
                    }
                });
            }catch(Exception e){android.util.Log.w("EarthWeather","Both weather providers failed",e);ui.post(()->toast(state.hasWeather()?getString(R.string.ew_offline_showing_last_known_weather):getString(R.string.ew_weather_unavailable_try_again_later)));}
        },"Current weather").start();
    }
    void locate(){
        if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},7);return;}
        LocationManager lm=getSystemService(LocationManager.class);
        try{String provider=lm.isProviderEnabled("network")?"network":"gps";
            Location last=lm.getLastKnownLocation(provider);if(last!=null){position(last);return;}
            locator=new LocationListener(){public void onLocationChanged(Location l){position(l);locator=null;}public void onStatusChanged(String p,int s,Bundle b){}public void onProviderEnabled(String p){}public void onProviderDisabled(String p){}};
            lm.requestSingleUpdate(provider,locator,getMainLooper());toast(getString(R.string.ew_locating));
        }catch(Exception e){toast(getString(R.string.ew_location_unavailable));}
    }
    void position(Location p){if(state.myLat!=p.getLatitude()||state.myLon!=p.getLongitude())state.weather=-1;state.myLat=p.getLatitude();state.myLon=p.getLongitude();state.location=true;state.save(this);if(visibleOptions!=null)visibleOptions.notifyDataSetChanged();if(state.weatherOn)weather();else toast(getString(R.string.ew_location_marked));}
    public void onRequestPermissionsResult(int code,String[] p,int[] result){super.onRequestPermissionsResult(code,p,result);if(code==7&&checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED)locate();}
    void configureBenchmark(){
        String scene=getIntent().getStringExtra("earth_scene");if(scene==null)return;
        benchmark=true;state=new EarthState();state.follow(true);state.km=12400;
        state.automatic=getIntent().getBooleanExtra("adaptive",false);
        state.clouds=getIntent().getBooleanExtra("bench_clouds",true);
        benchmarkLegacyDepth=getIntent().getBooleanExtra("legacy_depth",false);
        if(scene.equals("moon"))state.viewMoon(System.currentTimeMillis()/1000.);
        if(scene.equals("night")){state.night=true;state.lon=110;state.lat=27;state.km=593;}
        if(scene.equals("mountain")){state.peak=true;state.lon=86.925;state.lat=27.818;state.km=14;
            double tilt=81*EarthState.RAD,heading=37*EarthState.RAD;
            state.yaw=-Math.atan2(Math.sin(tilt)*Math.sin(heading),Math.cos(tilt));
            state.pitch=Math.asin(Math.sin(tilt)*Math.cos(heading));
            state.roll=Math.atan2(-Math.sin(state.yaw),Math.cos(state.yaw)*Math.sin(state.pitch));}
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        if(benchmark&&intent.hasExtra("earth_scene")){
            setIntent(intent);
            configureBenchmark();
        }
    }
    @Override public java.util.Set<org.godotengine.godot.plugin.GodotPlugin> getHostPlugins(org.godotengine.godot.Godot engine){
        bridge=new EarthBridge(engine,this);return java.util.Collections.singleton(bridge);
    }
    protected void onResume(){
        super.onResume();
        Display.Mode mode=DisplayRefresh.fastestMode(getWindowManager().getDefaultDisplay());
        if(mode!=null){
            WindowManager.LayoutParams attributes=getWindow().getAttributes();
            attributes.preferredDisplayModeId=mode.getModeId();
            getWindow().setAttributes(attributes);
        }
        Wallpapers.call(this,"status",null);resumed=true;Choreographer.getInstance().postFrameCallback(frame);
    }
    protected void onPause(){resumed=false;Choreographer.getInstance().removeFrameCallback(frame);if(!benchmark)state.save(this);super.onPause();}
    @Override public void onBackPressed(){
        if(still&&!reading){stopStill(getString(R.string.ew_capture_canceled));return;}
        moveTaskToBack(true);
    }
    protected void onDestroy(){if(locator!=null)getSystemService(LocationManager.class).removeUpdates(locator);super.onDestroy();}
}
