package vn.nhip

import android.os.Bundle
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.*

data class ResultLine(val out:String, val err:String="", val code:Int=0) {
    fun checked():String {
        check(code==0 && !out.trimStart().startsWith("Error") &&
            !out.contains("SecurityException") && !err.contains("Exception")) {
            "exit $code • ${(err.ifBlank { out }).take(240)}"
        }
        return out
    }
    fun pack() = Bundle().apply {
        putString("o",out); putString("e",err); putInt("c",code)
    }
}

object Runner {
    private val io = Executors.newFixedThreadPool(2)
    @Volatile private var active:Process? = null
    fun cancel() { active?.destroyForcibly() }
    private fun drain(stream:InputStream) = io.submit(Callable {
        val buffer=ByteArrayOutputStream()
        stream.use {
            val chunk=ByteArray(4096)
            while (true) {
                val n=it.read(chunk)
                if (n<0) break
                check(buffer.size()+n<=196608) { "Output limit" }
                buffer.write(chunk,0,n)
            }
        }
        buffer.toString("UTF-8")
    })
    @Synchronized fun execute(words:List<String>, rish:String?=null):ResultLine {
        val builder = if (rish==null) ProcessBuilder(words) else ProcessBuilder(
            "/system/bin/app_process","-Djava.class.path=$rish","/system/bin","--nice-name=rish",
            "rikka.shizuku.shell.ShizukuShellLoader","-c",words.joinToString(" ")
        ).apply { environment()["RISH_APPLICATION_ID"]=SELF }
        val p=builder.start()
        active=p
        try {
            p.outputStream.close()
            val stdout=drain(p.inputStream)
            val stderr=drain(p.errorStream)
            check(p.waitFor(6,TimeUnit.SECONDS)) { "Timeout" }
            return ResultLine(stdout.get(1,TimeUnit.SECONDS),stderr.get(1,TimeUnit.SECONDS),p.exitValue())
        } finally {
            active=null
            p.destroyForcibly()
            p.inputStream.close()
            p.errorStream.close()
        }
    }
}
