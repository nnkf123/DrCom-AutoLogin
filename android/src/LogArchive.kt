package org.lightlink.portal

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

object LogArchive {
    private const val LIMIT=512*1024L
    private val worker=ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,ArrayBlockingQueue<Runnable>(128),
        ThreadPoolExecutor.DiscardPolicy())
    private val timeFormat=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    fun append(context:Context,event:String) {
        val c=context.applicationContext
        val now=ZonedDateTime.now(zone)
        val day=now.toLocalDate().toString()
        val line=(now.format(timeFormat)+"  "+safeLogEvent(event)+"\n").toByteArray(Charsets.UTF_8)
        worker.execute {
            try {
                val resolver=c.contentResolver
                val file="LightLink-"+day+".log"
                var uri=c.p.getString("log_uri","")?.takeIf {
                    c.p.getString("log_day","")==day && it.startsWith("content://media/")
                }?.let { Uri.parse(it) }
                if(uri!=null) {
                    val exists=runCatching { resolver.query(uri,arrayOf(MediaStore.MediaColumns._ID),null,null,null)
                        ?.use { it.moveToFirst() }==true }.getOrDefault(false)
                    if(!exists) uri=null
                }
                if(uri==null) {
                    val values=ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME,file)
                        put(MediaStore.MediaColumns.MIME_TYPE,"text/plain")
                        put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/LightLink/")
                    }
                    uri=checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
                    c.p.edit().putString("log_uri",uri.toString()).putString("log_day",day).commit()
                }
                val size=resolver.query(uri,arrayOf(MediaStore.MediaColumns.SIZE),null,null,null)
                    ?.use { if(it.moveToFirst()) it.getLong(0) else 0L } ?: 0L
                if(size+line.size>LIMIT) {
                    c.p.edit().putString("log_state","今日文件已达 512 KiB；明天继续记录").apply()
                    return@execute
                }
                checkNotNull(resolver.openOutputStream(uri,"wa")).use { it.write(line) }
                val display=resolver.query(uri,arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),null,null,null)
                    ?.use { if(it.moveToFirst()) it.getString(0) else null } ?: file
                c.p.edit().putString("log_state","已保存：下载/LightLink/"+display).apply()
            } catch(_:Exception) {
                // Preserve a local, directly ADB-readable fallback when MediaStore is unavailable.
                try {
                    val dir=checkNotNull(c.getExternalFilesDir("logs"))
                    val file=java.io.File(dir,"LightLink-"+day+".log")
                    if(file.length()+line.size<=LIMIT) {
                        file.appendBytes(line)
                        c.p.edit().putString("log_state","公共目录暂不可用，已转存应用外部文件 logs/"+file.name).apply()
                    } else c.p.edit().putString("log_state","今日备用日志已达 512 KiB；明天继续记录").apply()
                } catch(_:Exception) {
                    c.p.edit().putString("log_state","文件保存失败，最近记录仍保留在应用内").apply()
                }
            }
        }
    }
}
