package id.harness.hcbridge

import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationBarView
import id.harness.hcbridge.logic.FiveTapGate
import kotlinx.coroutines.*
import java.time.LocalDate

/** Consumer UI shell. UI preferences never change the scope or provenance of Health Connect sync. */
class MainActivity : AppCompatActivity() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
    private val t=AppLanguage::t
    private lateinit var container:FrameLayout
    private lateinit var nav:NavigationBarView
    private lateinit var top:MaterialToolbar
    private lateinit var overview:ConsumerDashboard
    private lateinit var data:ConsumerDashboard
    private lateinit var settings:ConsumerSettings
    private lateinit var bridge:BridgeModeView
    private lateinit var syncPanel:ConsumerSyncPanel
    private lateinit var syncScroll:ScrollView
    private lateinit var setup:InitialSetupView
    private var showSetup=false
    private var browseDate=LocalDate.now()
    private var current=R.id.nav_overview
    private var showSync=false
    private var snap:Snapshot?=null
    private var loadJob:Job?=null
    private var pollJob:Job?=null
    private var manualBusy=false
    private var periodicBusy=false
    private val debugGate=FiveTapGate()
    private var debugBusy=false
    private var pendingReport:DebugExport.Report?=null
    private val debugPicker=registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")){uri->
        val report=pendingReport;pendingReport=null
        if(uri!=null&&report!=null)scope.launch{
            try{DebugExport.saveToUri(this@MainActivity,uri,report);toast(t("脱敏日志已保存","Sanitized log saved"))}
            catch(e:CancellationException){throw e}
            catch(_:Exception){toast(t("日志保存失败","Could not save log"))}
            finally{debugBusy=false}
        }else debugBusy=false
    }

    override fun attachBaseContext(newBase:android.content.Context) {
        AppLanguage.restore(newBase)
        super.attachBaseContext(AppLanguage.localizedContext(newBase))
    }

    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        applySystemBarAppearance()
        setContentView(R.layout.activity_shell)
        container=findViewById(R.id.container);nav=findViewById(R.id.nav);top=findViewById(R.id.topBar)
        browseDate=b?.getString("browse_date")?.let{runCatching{LocalDate.parse(it)}.getOrNull()}?:LocalDate.now()
        fun dashboard(page:PresentationPrefs.Page)=ConsumerDashboard(this,page,
            initialDate=browseDate,onDate={day->browseDate=day;overview.setDate(day);data.setDate(day);reload()},
            onMetric={key->startActivity(Intent(this,MetricDetailActivity::class.java).putExtra("metric",key).putExtra("date",browseDate.toString()))},
            onEdit={MetricEditor.show(this,page){overview.refreshVisibility();data.refreshVisibility();reload()}},
            onSync={requestSync()},onSyncDetail={openSync()},
            onLogin={openLogin()},onPermissions={openPermissions()},onMiFitness={openMiFitness()})
        overview=dashboard(PresentationPrefs.Page.OVERVIEW)
        data=dashboard(PresentationPrefs.Page.DATA)
        settings=ConsumerSettings(this,onBrandTap={brandTap()},onMode={MetricEditor.showMode(this){show(R.id.nav_overview)}},
            onTheme={selectAppearance()},onLanguage={selectLanguage()},onRefresh={reload()},onOpenData={
                if(simple())MaterialAlertDialogBuilder(this)
                    .setMessage(t("切换到完整模式查看健康数据？","Switch to full mode to view health data?"))
                    .setPositiveButton(t("切换","Switch")){_,_->PresentationPrefs.setMode(this,PresentationPrefs.Mode.FULL);show(R.id.nav_data)}
                    .setNegativeButton(t("取消","Cancel"),null).show()
                else show(R.id.nav_data)
            })
        bridge=BridgeModeView(this,BridgeModeView.Callbacks(
            onSync={requestSync()},onHistory={show(R.id.nav_settings);settings.openHistory()},
            onSettings={show(R.id.nav_settings)},onFull={PresentationPrefs.setMode(this,PresentationPrefs.Mode.FULL);show(R.id.nav_overview)},
            onAutoSync={enabled->Prefs.setAutoSyncPaused(this,!enabled);SyncWorker.schedule(this);reload()},
            onLogin={openLogin()},onPermissions={openPermissions()},onOpenMiFitness={openMiFitness()}
        ))
        setup=InitialSetupView(this,onLogin={openLogin()},onAccess={openPermissions()},
            onContinue={
                val value=snap
                if(value==null)reload() else if(!value.hasCreds)openLogin()
                else if(!value.hcOk||value.coreMissing>0)openPermissions() else finishSetup()
            },onSkip={finishSetup()})
        syncPanel=ConsumerSyncPanel(this){reload()}
        syncScroll=ScrollView(this).apply{isFillViewport=true;addView(syncPanel.root)}
        for(v in listOf(overview.root,data.root,settings.root,bridge,syncScroll,setup)){
            container.addView(v,FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT))
            v.visibility=View.GONE
        }
        nav.setOnItemSelectedListener { item -> if(current!=item.itemId||showSync) show(item.itemId);true }
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){
            override fun handleOnBackPressed(){
                if(showSetup){finishSetup();return}
                if(showSync){showSync=false;show(current);return}
                if(current==R.id.nav_settings&&settings.back())return
                if(current!=R.id.nav_overview){show(R.id.nav_overview);return}
                isEnabled=false;onBackPressedDispatcher.onBackPressed();isEnabled=true
            }
        })
        SyncWorker.runHistory(this)
        val manager=WorkManager.getInstance(this)
        manager.getWorkInfosForUniqueWorkLiveData("hc-sync-now").observe(this){infos->
            val was=manualBusy;manualBusy=infos.any{it.state==WorkInfo.State.RUNNING||it.state==WorkInfo.State.ENQUEUED||it.state==WorkInfo.State.BLOCKED}
            overview.setBusy(manualBusy||periodicBusy);bridge.setBusy(manualBusy||periodicBusy)
            if(was&&!manualBusy)reload()
        }
        manager.getWorkInfosForUniqueWorkLiveData(SyncWorker.WORK_NAME).observe(this){infos->
            val was=periodicBusy;periodicBusy=infos.any{it.state==WorkInfo.State.RUNNING}
            overview.setBusy(manualBusy||periodicBusy);bridge.setBusy(manualBusy||periodicBusy)
            if(was&&!periodicBusy)reload()
        }
        current=b?.getInt("selected_page",R.id.nav_overview)?:R.id.nav_overview
        if(simple()&&current==R.id.nav_data)current=R.id.nav_overview
        show(current)
    }

    override fun onSaveInstanceState(outState:Bundle){
        outState.putInt("selected_page",current);outState.putString("browse_date",browseDate.toString());super.onSaveInstanceState(outState)
    }

    private fun simple()=PresentationPrefs.mode(this)==PresentationPrefs.Mode.SIMPLE

    private fun show(id:Int){
        showSync=false
        showSetup=false
        setup.visibility=View.GONE
        current=if(simple()&&id==R.id.nav_data)R.id.nav_overview else id
        if(current!=R.id.nav_settings)debugGate.reset()
        overview.root.visibility=if(current==R.id.nav_overview&&!simple())View.VISIBLE else View.GONE
        bridge.visibility=if(current==R.id.nav_overview&&simple())View.VISIBLE else View.GONE
        data.root.visibility=if(current==R.id.nav_data&&!simple())View.VISIBLE else View.GONE
        settings.root.visibility=if(current==R.id.nav_settings)View.VISIBLE else View.GONE
        syncScroll.visibility=View.GONE
        nav.visibility=if(simple())View.GONE else View.VISIBLE
        if(!simple()&&nav.selectedItemId!=current)nav.selectedItemId=current
        top.navigationIcon=if(simple()&&current==R.id.nav_settings)getDrawable(R.drawable.ic_arrow_back) else null
        top.setNavigationOnClickListener{if(current==R.id.nav_settings&&!settings.back())show(R.id.nav_overview)}
        top.title=when(current){ R.id.nav_data->t("数据","Data");R.id.nav_settings->t("设置","Settings");else->"Health Bridge" }
        top.menu.clear()
        if(current!=R.id.nav_settings){
            if(simple()){
                top.menu.add(0,1,0,t("设置","Settings")).setIcon(R.drawable.ic_settings).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }else{
                top.menu.add(0,2,0,t("编辑指标","Edit metrics")).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                top.menu.add(0,3,1,t("同步详情","Sync details")).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            }
        }
        top.setOnMenuItemClickListener{item->
            when(item.itemId){
                1->{show(R.id.nav_settings);true}
                2->{val page=if(current==R.id.nav_data)PresentationPrefs.Page.DATA else PresentationPrefs.Page.OVERVIEW
                    MetricEditor.show(this,page){overview.refreshVisibility();data.refreshVisibility();reload()};true}
                3->{openSync();true}
                else->false
            }
        }
        render()
        reload()
    }

    private fun openSync(){
        showSync=true
        for(v in listOf(overview.root,data.root,settings.root,bridge))v.visibility=View.GONE
        syncScroll.visibility=View.VISIBLE;nav.visibility=View.GONE
        top.title=t("同步详情","Sync details")
        top.navigationIcon=getDrawable(R.drawable.ic_arrow_back)
        top.setNavigationOnClickListener{show(current)}
        top.menu.clear()
        syncPanel.render(snap);reload()
    }

    private fun render(){
        val s=snap
        if(showSetup){if(s!=null)setup.render(s);return}
        when{
            showSync->syncPanel.render(s)
            current==R.id.nav_settings->settings.render(s)
            current==R.id.nav_data->data.update(s,manualBusy||periodicBusy)
            simple()->if(s!=null)bridge.render(s)
            else->overview.update(s,manualBusy||periodicBusy)
        }
    }

    private fun reload(){
        loadJob?.cancel()
        loadJob=scope.launch{
            try{
                val keys=when{
                    showSync || showSetup || simple() || current==R.id.nav_settings -> emptyList()
                    current==R.id.nav_data -> PresentationPrefs.visible(this@MainActivity,PresentationPrefs.Page.DATA)
                    else -> PresentationPrefs.visible(this@MainActivity,PresentationPrefs.Page.OVERVIEW)
                }
                val s=Snapshot.load(this@MainActivity,keys,browseDate)
                snap=s
                // Upgrading an existing connected install never reopens onboarding.
                val prefs=getSharedPreferences("setup_flow",MODE_PRIVATE)
                if(!prefs.getBoolean("seen",false)&&!showSetup){
                    if(s.hasCreds) prefs.edit().putBoolean("seen",true).apply()
                    else if(current==R.id.nav_overview&&!showSync)openSetup()
                }
                render()
            }catch(e:CancellationException){throw e}
            catch(_:Exception){toast(t("暂时无法刷新，请重试","Unable to refresh; please retry"))}
        }
    }

    override fun onResume(){
        super.onResume()
        reload()
        pollJob?.cancel()
        pollJob=scope.launch{
            var previous=SyncStatus.lastModified(this@MainActivity)
            while(isActive){
                delay(2000)
                if(current==R.id.nav_settings&&!showSync)settings.renderHistoryProgress()
                val m=SyncStatus.lastModified(this@MainActivity)
                if(m!=previous){previous=m;reload()}
            }
        }
    }
    override fun onPause(){pollJob?.cancel();pollJob=null;super.onPause()}
    override fun onDestroy(){settings.close();scope.cancel();super.onDestroy()}

    private fun openSetup(){
        showSetup=true
        for(v in listOf(overview.root,data.root,settings.root,bridge,syncScroll))v.visibility=View.GONE
        setup.visibility=View.VISIBLE;nav.visibility=View.GONE
        top.title="Health Bridge";top.menu.clear()
        top.navigationIcon=null
        snap?.let{setup.render(it)}
    }
    private fun finishSetup(){
        getSharedPreferences("setup_flow",MODE_PRIVATE).edit().putBoolean("seen",true).apply()
        show(R.id.nav_overview)
    }
    private fun requestSync(){
        val s=snap
        if(s==null){reload();return}
        if(!s.hasCreds||s.status?.optString("state")=="auth-failed"){openLogin();return}
        if(!s.hcOk||s.coreMissing>0){openPermissions();return}
        if(manualBusy)return
        manualBusy=true
        overview.setBusy(true);bridge.setBusy(true)
        SyncWorker.runNow(this)
        toast(t("同步已排队","Sync queued"))
        reload()
    }
    private fun openLogin(){startActivity(Intent(this,LoginActivity::class.java))}
    private fun openPermissions(){startActivity(Intent(this,FixActivity::class.java))}
    private fun openMiFitness(){val intent=UpstreamKick.miLaunchIntent(this);if(intent!=null)startActivity(intent)else toast(t("请先安装小米运动健康","Install Mi Fitness first"))}

    private fun selectLanguage(){
        MaterialAlertDialogBuilder(this).setTitle(t("选择语言","Choose language"))
            .setSingleChoiceItems(arrayOf("简体中文","English"),if(AppLanguage.english)1 else 0){d,i->
                d.dismiss();if((i==1)!=AppLanguage.english){AppLanguage.select(this,i==1)}
            }.setNegativeButton(t("取消","Cancel"),null).show()
    }

    private fun selectAppearance(){
        val modes=ConsumerAppearance.Mode.entries
        val layout=android.widget.LinearLayout(this).apply{orientation=android.widget.LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),dp(8))}
        val group=android.widget.RadioGroup(this).apply{orientation=android.widget.RadioGroup.VERTICAL}
        val modeLabels=listOf(t("跟随系统","System default"),t("浅色","Light"),t("深色","Dark"))
        val buttons=modeLabels.map{label->android.widget.RadioButton(this).apply{id=View.generateViewId();text=label;minHeight=dp(48)}}
        for(btn in buttons)group.addView(btn)
        group.check(buttons[modes.indexOf(ConsumerAppearance.mode(this))].id);layout.addView(group)
        val dynamic=com.google.android.material.materialswitch.MaterialSwitch(this).apply{
            text=t("跟随系统配色","Use system colors");isChecked=Prefs.dynColorOn(this@MainActivity);minHeight=dp(48)
        };layout.addView(dynamic)
        MaterialAlertDialogBuilder(this).setTitle(t("外观","Appearance")).setView(layout)
            .setPositiveButton(t("完成","Done")){_,_->
                val oldMode=ConsumerAppearance.mode(this)
                val changedDynamic=Prefs.dynColorOn(this)!=dynamic.isChecked
                Prefs.setDynColorOn(this,dynamic.isChecked)
                val index=buttons.indexOfFirst{it.id==group.checkedRadioButtonId}.coerceAtLeast(0)
                ConsumerAppearance.select(this,modes[index])
                // AppCompat recreates active activities for an effective night-mode change.
                val oldDark=ConsumerPalette.isDark(top)
                val newDark=when(modes[index]){
                    ConsumerAppearance.Mode.DARK->true
                    ConsumerAppearance.Mode.LIGHT->false
                    ConsumerAppearance.Mode.SYSTEM->resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK==android.content.res.Configuration.UI_MODE_NIGHT_YES
                }
                if(changedDynamic&&(oldMode==modes[index]||oldDark==newDark)) recreate()
            }.setNegativeButton(t("取消","Cancel"),null).show()
    }
    private fun brandTap(){
        if(!debugGate.tap(android.os.SystemClock.elapsedRealtime())||debugBusy)return
        debugBusy=true
        scope.launch{
            try{
                val report=DebugExport.prepare(this@MainActivity)
                if(android.os.Build.VERSION.SDK_INT>=android.os.Build.VERSION_CODES.Q){
                    val path=DebugExport.saveToDownloads(this@MainActivity,report)
                    toast(t("脱敏日志已保存：$path","Sanitized log saved: $path"));debugBusy=false
                }else{pendingReport=report;debugPicker.launch(report.name)}
            }catch(e:CancellationException){debugBusy=false;throw e}
            catch(_:Exception){debugBusy=false;toast(t("日志导出失败，请重试","Export failed; try again"))}
        }
    }
}
