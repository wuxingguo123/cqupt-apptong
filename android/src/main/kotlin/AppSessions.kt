package cn.cqupt.apptong

import android.content.Context

/** One owner for live clients. Never retain an Activity or write a session to disk. */
internal class AppSessions private constructor(private val app:Context){
    val vault=Vault(app)
    val campus=AttendanceSession(vault)
    val card=SignedInCard()
    val plans=PlanCache(java.io.File(app.cacheDir,"library-plans"))
    val tasks=WorkCache(vault)

    companion object{
        private var owner:AppSessions?=null
        @Synchronized fun get(context:Context):AppSessions{
            val app=context.applicationContext
            return owner?.takeIf{it.app===app}?:AppSessions(app).also{owner=it}
        }
    }
}

/** Serialize the initial request, including failures. A failed attempt needs explicit re-entry. */
class LoginOnce<T:Any>{
    private val lock=Any()
    @Volatile private var value:T?=null
    @Volatile private var paused=false
    private val singleFlight=Any()
    fun get(create:()->T):T=synchronized(singleFlight){
        ensure(!paused,"登录已暂停，请在个人页重新登录。")
        value?.let{return it}
        val result=try{create()}catch(e:Exception){pause();throw e}
        synchronized(lock){
            ensure(!paused,"账号状态已变化，请刷新。")
            value=result
        }
        result
    }
    fun pause()=synchronized(lock){paused=true;value=null}
    fun isPaused()=paused
}
