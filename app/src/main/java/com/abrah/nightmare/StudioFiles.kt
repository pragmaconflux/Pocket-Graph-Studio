package com.abrah.nightmare

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.content.Intent
import android.provider.OpenableColumns
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Stock files remain in the verified pack. All workflows reference one private library by name. */
internal class StudioFiles(private val context:Context) {
    private val weights by lazy {
        StudioWeights(context.assets.open("studio-moss-shapes.json").bufferedReader().use { it.readText() })
    }
    private val registry=context.getSharedPreferences("studio-weight-digests",Context.MODE_PRIVATE)
    internal fun folder(key:String):File = if(key=="lora") BackendProcess.lorasDir(context)
        else File(context.noBackupFilesDir,"studio-weights/$key")
    private fun valid(key:String,name:String) = if(key=="lora") StudioGraph.validAdapter(name)
        else StudioGraph.validPart(key,name)
    private fun files(key:String)=folder(key).listFiles().orEmpty().filter { it.isFile && valid(key,it.name) }
    fun statedTrigger(name:String)=if(valid("lora",name)) statedTrigger(File(folder("lora"),name)) else ""
    fun options(key:String):List<String> {
        val stock=when(key) {
            "model" -> StudioType.MODEL.defaults.getValue(key)
            "encoder" -> StudioType.CLIP.defaults.getValue(key)
            "vae" -> StudioType.VAE.defaults.getValue(key)
            "lora" -> PocketComfy.SPEED
            else -> error("Unknown component.")
        }
        val linked=if(key=="encoder" || key=="model") listOfNotNull(linkName(key)?.takeIf{isLinked(key,it)}) else emptyList()
        return (listOf(stock)+files(key).map { it.name }.sorted()+linked).distinct()
    }

    private fun linkName(key:String)=when(key){"encoder"->ENCODER_NAME;"model"->BASE_NAME;else->null}
    fun isLinked(key:String,name:String)=name==linkName(key) && registry.contains("link-$key") && !File(folder(key),name).exists()
    suspend fun link(key:String,uri:Uri):String {
        val name=requireNotNull(linkName(key))
        require(!File(folder(key),name).exists()){"A verified local copy already exists. Remove it first if you prefer a link."}
        val resolver=context.contentResolver
        val job=currentCoroutineContext()
        val expectedLength=if(key=="model")BASE_BYTES else ENCODER_BYTES
        val expectedHash=if(key=="model")BASE_HASH else ENCODER_HASH
        val stamp=resolver.openFileDescriptor(uri,"r")!!.let{fd->
            ParcelFileDescriptor.AutoCloseInputStream(fd).use{input->
                val before=snapshot(fd)
                StudioFileCheck.verify(name,expectedLength,expectedHash,before,{
                    job.ensureActive()
                    Os.lseek(fd.fileDescriptor,0L,OsConstants.SEEK_SET)
                    LabRead.digest(input,expectedLength){job.ensureActive()}
                },{snapshot(fd)}).key()
            }
        }
        resolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val old=registry.getString("link-$key",null)
        check(registry.edit().putString("link-$key",uri.toString()).putString("stamp-$key",stamp).commit())
        if(old!=null && old!=uri.toString())releaseLink(old)
        return name
    }
    private fun releaseLink(uri:String){
        runCatching{context.contentResolver.releasePersistableUriPermission(Uri.parse(uri),Intent.FLAG_GRANT_READ_URI_PERMISSION)}
    }
    private fun unlink(key:String) {
        val uri=registry.getString("link-$key",null)?:return
        if(registry.edit().remove("link-$key").remove("stamp-$key").commit())releaseLink(uri)
    }
    fun chatModel():File{
        val f=File(folder("encoder"),ENCODER_NAME)
        require(isLinked("encoder",f.name) || (f.length()==ENCODER_BYTES && digest("encoder",f)==ENCODER_HASH)){
            "Import or link the verified Huihui Qwen3.5 9B encoder under Models first."
        }
        return f
    }
    private fun digest(key:String,f:File):String? {
        val parts=registry.getString("$key/${f.name}",null)?.split('|') ?: return null
        return parts.getOrNull(2)?.takeIf { parts[0]==f.length().toString() && parts[1]==f.lastModified().toString() }
    }
    private fun register(key:String,f:File,hash:String) {
        check(registry.edit().putString("$key/${f.name}","${f.length()}|${f.lastModified()}|$hash").commit()) {
            "Could not register the file. Check free space."
        }
    }

    suspend fun import(key:String,uri:Uri,parts:List<Uri>?=null,expected:String?=null,progress:(Int)->Unit={}):String {
        val cr=context.contentResolver
        fun metadata(doc:Uri)=cr.query(doc,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use {
            require(it.moveToFirst()) { "Cannot open document." }
            it.getString(0).orEmpty() to if(it.isNull(1)) -1L else it.getLong(1)
        } ?: error("Cannot read the filename.")
        val ordered=parts?.let { docs ->
            require(key=="encoder")
            StudioEncoder.order(docs.map { metadata(it).first }.toTypedArray()).map { docs[it] }
        }
        val (name,bytes)=if(ordered!=null) ENCODER_NAME to ENCODER_BYTES else metadata(uri)
        require(name.trim()==name && valid(key,name)) { "Choose a compatible model file with a simple filename." }
        if(key=="encoder" && bytes==5_379_417_312L)
            throw StudioEncoder.Invalid("That size matches the stock encoder. Select Qwen3.5 9B in the list, or import the Huihui GGUF (5,325,940,384 bytes).","stock size bytes=$bytes")
        val known=when(key) {
            "model" -> if(StudioNative.classic(name)) null else StudioNative.quants[name]?.first ?: BASE_BYTES
            "encoder" -> ENCODER_BYTES
            else -> null
        }
        // Some document providers only report a 32-bit size. For the encoder, verify actual bytes.
        if(key!="encoder" && known!=null && bytes>0) require(bytes==known) { "Unexpected size. Select the original file for a supported quantization." }
        val dir=folder(key)
        check(dir.isDirectory || dir.mkdirs()) { "Cannot create the Studio model library." }
        val candidates=files(key)
        val temp=File.createTempFile("import-", ".partial",dir)
        val job=currentCoroutineContext()
        val buffer=ByteArray(1024*1024)
        val md=MessageDigest.getInstance("SHA-256")
        fun finishHash()=md.digest().joinToString(""){ "%02x".format(it.toInt() and 255) }
        fun read(copy:Boolean):String {
            if(key=="encoder") {
                if(copy) check(dir.usableSpace >= ENCODER_BYTES + 64L*1024*1024) {
                    "Free at least 5.4 GB of internal storage for the Huihui import."
                }
                return (if(copy) temp.outputStream() else null).use { out ->
                    val hash=StudioEncoder.verify(ordered!=null, { i ->
                        cr.openInputStream(ordered?.get(i) ?: uri) ?: error("Cannot open encoder data.")
                    }, out, { job.ensureActive() }, { i -> progress(i) })
                    out?.fd?.sync()
                    hash
                }
            }
            val input=cr.openInputStream(uri) ?: error("Cannot open file.")
            input.use {
                val stream=if(copy) temp.outputStream() else null
                stream.use { out ->
                    var size=0L
                    while(true) {
                        job.ensureActive()
                        val n=input.read(buffer)
                        if(n<0) break
                        size+=n
                        require(size<=(known ?: if(key=="model")7_500_000_000L else 2_147_483_648L)) { "File exceeds the supported size." }
                        md.update(buffer,0,n)
                        out?.write(buffer,0,n)
                    }
                    require(bytes<=0 || size==bytes) { "Incomplete document." }
                    out?.fd?.sync()
                }
            }
            return finishHash()
        }
        try {
            // Avoid even a temporary second multi-GB copy of a previously registered file.
            if(candidates.any { it.length()==bytes && digest(key,it)!=null }) {
                val sum=read(false)
                require(expected==null || expected==sum){"File does not match the pack checksum."}
                candidates.firstOrNull { digest(key,it)==sum }?.let { return it.name }
            }
            val hash=read(true)
            require(expected==null || expected==hash){"File does not match the pack checksum."}
            candidates.firstOrNull { digest(key,it)==hash }?.let { return it.name }
            val label=when(key) {
                "model" -> when {
                    hash==BASE_HASH -> BASE_NAME
                    StudioNative.quants[name]?.second==hash -> name
                    StudioNative.classic(name) -> {StudioNative.family(temp);name}
                    else -> error("Use verified MOSS Base Q4_0 or the original MOSS-Image-SFT-Q4_K_M or Q5_K_M GGUF.")
                }
                "encoder" -> { check(hash==ENCODER_HASH); ENCODER_NAME }
                "vae" -> {
                    if(hash==STOCK_VAE) return StudioType.VAE.defaults.getValue("vae")
                    weights.vae(temp)
                    name
                }
                "lora" -> {
                    require(hash!=OLD_SPEED && hash!=PREVIOUS_SPEED && name!="lora_latest.safetensors"){"The old eight-step SFT adapter was retired. Select the stock four-step LoRA."}
                    require(hash!="173c30d319b18d7dfda78e53883a8953d747696a5ad17dae06d389891c0c5628"){"Choose the stock four-step LoRA. This version is scaled for ComfyUI."}
                    if(hash==STOCK_SPEED) return PocketComfy.SPEED
                    require(name!=PocketComfy.SPEED) { "Rename the adapter. That name belongs to the speed LoRA." }
                    require(name!=BASE_LORA || hash==BASE_SPEED) { "Incorrect Base speed LoRA. Use the lodestones Base 8-step checkpoint." }
                    weights.lora(temp)
                    if(hash==BASE_SPEED) BASE_LORA else name
                }
                else -> error("Unsupported file.")
            }
            job.ensureActive()
            val file=File(dir,label)
            if(file.exists()) {
                // Pre-0.4 imports do not yet have a digest.
                file.inputStream().use { src ->
                    while(true) {
                        job.ensureActive()
                        val n=src.read(buffer)
                        if(n<0) break
                        md.update(buffer,0,n)
                    }
                }
                require(finishHash()==hash) { "A different file has this name. Rename the new file before importing." }
                register(key,file,hash)
                return label
            }
            check(temp.renameTo(file)) { "Could not save the file." }
            try { register(key,file,hash) } catch(e:Exception) { file.delete(); throw e }
            if(label==linkName(key))unlink(key)
            return label
        } finally { temp.delete() }
    }

    fun remove(key:String,name:String) {
        require(key in listOf("lora","encoder","model","vae") && valid(key,name) && name!=options(key).first())
        if(isLinked(key,name)){unlink(key);return}
        val file=File(folder(key),name)
        require(file.isFile && file.delete()) {"Could not remove the private copy."}
        registry.edit().remove("$key/$name").apply()
    }
    // Only reuse expensive tensor schema checks for verified, private files
    // in one queue. Re-check selection and compatibility on every pass.
    data class Validated(val file:File,val length:Long,val modified:Long,val digest:String)
    fun resolve(p:StudioPlan,checked:MutableSet<Validated>):Map<String,File> {
        fun validate(file:File,hash:String?,check:()->Unit){
            if(hash==null){check();return}
            val stamp=Validated(file,file.length(),file.lastModified(),hash)
            if(stamp !in checked){check();checked.add(stamp)}
        }
        p.adapters.forEach { (name,_) ->
            val file=File(folder("lora"),name)
            require(StudioGraph.validAdapter(name) && file.isFile) { "Import the missing LoRA or bypass its node." }
            val hash=digest("lora",file)
            if(hash==BASE_SPEED)require(p.parts["model"]==BASE_NAME && p.speed==0.0) { "Select MOSS Base and bypass the SFT speed LoRA." }
            require(hash!=OLD_SPEED && hash!=PREVIOUS_SPEED) { "Bypass the retired eight-step SFT LoRA." }
            validate(file,hash){weights.lora(file)}
        }
        return p.parts.map { (key,name) ->
            require(StudioGraph.validPart(key,name))
            val file=File(folder(key),name)
            if(isLinked(key,name))return@map (if(key=="model")"dit.gguf" else "llm.gguf") to file
            val hash=digest(key,file)
            require(file.isFile && hash!=null) { "Missing or changed $key file. Reimport it in its loader." }
            val part=when(key) {
                "model" -> {
                    require((name==BASE_NAME && hash==BASE_HASH && file.length()==BASE_BYTES) ||
                        StudioNative.quants[name]==(file.length() to hash) || StudioNative.classic(name))
                    "dit.gguf"
                }
                "encoder" -> { require(hash==ENCODER_HASH && file.length()==ENCODER_BYTES); "llm.gguf" }
                "vae" -> { validate(file,hash){weights.vae(file)}; "vae.safetensors" }
                else -> error("Unknown component.")
            }
            part to file
        }.toMap()
    }
    companion object {
        private fun snapshot(fd:ParcelFileDescriptor):StudioFileCheck.Stamp {
            val st=Os.fstat(fd.fileDescriptor)
            require(OsConstants.S_ISREG(st.st_mode) && Os.lseek(fd.fileDescriptor,0L,OsConstants.SEEK_SET)==0L){"Choose a seekable file on internal storage."}
            return StudioFileCheck.Stamp(st.st_dev,st.st_ino,st.st_size,st.st_mtime,st.st_ctime)
        }
        @JvmStatic fun openWeight(c:Context,file:File):ParcelFileDescriptor{
            if(file.isFile)return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
            val key=file.parentFile!!.name
            val lib=StudioFiles(c)
            require(lib.isLinked(key,file.name)){"Missing $key. Import it again."}
            val uri=Uri.parse(lib.registry.getString("link-$key",null)!!)
            val fd=runCatching{c.contentResolver.openFileDescriptor(uri,"r")}.getOrNull()
                ?:error("Cannot reopen linked $key. Link it again or import a copy.")
            try{
                require(snapshot(fd).key()==lib.registry.getString("stamp-$key",null)){"Linked $key changed. Verify it again in Models."}
                return fd
            }catch(e:Exception){fd.close();throw e}
        }
        const val BASE_SPEED="f0e6cd07f222dfaea798afe3b796e2c2995cadfd44ad56e02ca616f0467aec28"
        const val BASE_LORA="MOSS-Base-8step.safetensors"
        const val BASE_NAME="MOSS-Image-Base-Q4_0.gguf"
        const val ENCODER_NAME="Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf"
        private const val BASE_BYTES=3217359072L
        private const val ENCODER_BYTES=StudioEncoder.BYTES
        private const val BASE_HASH="3223c0e2ddce6aaa1f83aecf30abbc117ce27afd1920da5e8d59ef5254dc3eec"
        private const val ENCODER_HASH=StudioEncoder.HASH
        private const val STOCK_SPEED="ee75c67bccdb11343e419b8434e904dbcaec8e7f443b3b722cc4924a69424767"
        private const val OLD_SPEED="4abb14e39c1a59018907581e609f43616ec6810126144ec2b1d2e6f8969628fe"
        private const val PREVIOUS_SPEED="be82ab2bef78194651815bb6de443cec67553e01c14559f2ad365449445f0452"
        private const val STOCK_VAE="c3bdf94dc67ec69b30ea9fe1fa8340085679cae64d019f7c7e4a9921f1a7f17a"
    }
}
