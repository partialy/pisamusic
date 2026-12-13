package cn.partialy.pm.conceptvip.checkin

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/** Unique account/day reservation, persisted before any authorized claim. Stores no credentials. */
internal class ConceptVipClaimStore(context:Context):SQLiteOpenHelper(
    context.applicationContext,File(context.applicationContext.noBackupFilesDir,"concept-vip-claims.db").absolutePath,null,1
),ConceptVipClaimJournal{
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE claim_attempt (userid TEXT NOT NULL, day TEXT NOT NULL, reserved_at INTEGER NOT NULL, confirmed INTEGER NOT NULL CHECK(confirmed IN (0,1)), PRIMARY KEY(userid,day))")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){
        error("未知领取记录库版本")
    }
    private fun validate(userid:String,day:String){
        require(userid.matches(Regex("[1-9][0-9]{0,29}"))&&day.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")))
    }
    override fun read(userid:String,day:String):ClaimAttempt?{
        validate(userid,day)
        return readableDatabase.query("claim_attempt",arrayOf("reserved_at","confirmed"),"userid=? AND day=?",arrayOf(userid,day),null,null,null).use{
            if(!it.moveToFirst())null else ClaimAttempt(userid,day,it.getLong(0),it.getInt(1)==1)
        }
    }
    override fun reserve(attempt:ClaimAttempt):Boolean{
        validate(attempt.userid,attempt.day)
        require(attempt.reservedAt>0)
        val values=ContentValues().apply{
            put("userid",attempt.userid);put("day",attempt.day);put("reserved_at",attempt.reservedAt);put("confirmed",if(attempt.confirmed)1 else 0)
        }
        return writableDatabase.insertWithOnConflict("claim_attempt",null,values,SQLiteDatabase.CONFLICT_IGNORE)!=-1L
    }
    override fun confirm(userid:String,day:String){
        validate(userid,day)
        val values=ContentValues().apply{put("confirmed",1)}
        check(writableDatabase.update("claim_attempt",values,"userid=? AND day=?",arrayOf(userid,day))==1){"领取记录不存在"}
    }
}
