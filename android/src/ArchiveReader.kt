package org.lightlink.portal

import android.content.ContentUris
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.InputStream
import java.time.LocalDate

data class ArchiveResult(val entries:List<String>,val notice:String="")
private const val MAX_ARCHIVE=512*1024
private fun InputStream.boundedText():String {
    val out=java.io.ByteArrayOutputStream()
    val buffer=ByteArray(8192)
    var remain=MAX_ARCHIVE
    while(remain>0){
        val n=read(buffer,0,minOf(buffer.size,remain));if(n<=0)break
        out.write(buffer,0,n);remain-=n
    }
    return out.toString("UTF-8")
}
// Only this app's own dated archives. No storage permission, arbitrary document reads, or credentials.
fun readOwnLogDay(c:Context,date:LocalDate):ArchiveResult{
    val day=date.toString()
    val name="LightLink-"+day+".log"
    val entries=mutableListOf<String>()
    var found=false
    var problem=false
    fun merge(text:String){text.lineSequence().mapNotNull{parseArchiveLine(it,day)}.forEach{entries.add(it)}}
    try{
        val resolver=c.contentResolver
        val collection=MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val cols=arrayOf(MediaStore.MediaColumns._ID,MediaStore.MediaColumns.DISPLAY_NAME)
        val where="${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=? AND (${MediaStore.MediaColumns.DISPLAY_NAME}=? OR ${MediaStore.MediaColumns.DISPLAY_NAME}=?)"
        resolver.query(collection,cols,where,arrayOf(Environment.DIRECTORY_DOWNLOADS+"/LightLink/",c.packageName,name,name+".txt"),null)?.use{cur->
            var files=0
            while(cur.moveToNext()&&files++<4){
                val uri=ContentUris.withAppendedId(collection,cur.getLong(0))
                found=true
                try{resolver.openInputStream(uri)?.use{merge(it.boundedText())}?:run{problem=true}}catch(_:Exception){problem=true}
            }
        }
    }catch(_:Exception){problem=true}
    try{
        val root=c.getExternalFilesDir("logs")
        if(root!=null){
            val file=java.io.File(root,name)
            if(file.isFile&&file.canonicalFile.parentFile==root.canonicalFile){found=true;file.inputStream().use{merge(it.boundedText())}}
        }
    }catch(_:Exception){problem=true}
    val sorted=entries.asReversed().sortedByDescending{it.substring(0,19)}
    val notice=when{
        !found&&problem -> "无法读取当日日志，请重试"
        !found -> "该日期没有已保存的日志"
        problem -> "部分日志无法读取"
        sorted.isEmpty() -> "该日期没有有效日志"
        else -> ""
    }
    return ArchiveResult(sorted,notice)
}
