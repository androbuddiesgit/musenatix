package id.moodbyte.slotproof

import org.json.JSONObject

/**
 * Semua JavaScript injeksi ke halaman muse.ai terpusat di sini.
 * Kalau Meta mengubah DOM, file inilah yang diperbarui — logika Kotlin tidak berubah.
 * Setiap snippet defensif: try/catch, mengembalikan JSON string, tidak pernah throw.
 * Heuristik, bukan jaminan: pemanggil WAJIB menyediakan fallback manual (clipboard).
 */
object JsSnippets {

    private const val VISIBLE_FN = """
        function __vis(el){
          if(!el) return false;
          var r = el.getBoundingClientRect();
          if(r.width < 2 || r.height < 2) return false;
          var s = window.getComputedStyle(el);
          return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
        }
    """

    private const val COMPOSER_FN = """
        function __composer(){
          var els = Array.prototype.slice.call(
            document.querySelectorAll('textarea, [contenteditable="true"], [contenteditable=""]')
          ).filter(__vis);
          if(!els.length) return null;
          // Composer biasanya paling bawah di layar.
          els.sort(function(a,b){
            return b.getBoundingClientRect().bottom - a.getBoundingClientRect().bottom;
          });
          return els[0];
        }
    """

    /** Isi composer dengan teks. Hasil JSON: {"ok":bool,"how":"textarea|editable","error":"..."} */
    fun fillComposer(text: String): String {
        val quoted = JSONObject.quote(text)
        return """
        (function(){
          try {
            $VISIBLE_FN
            $COMPOSER_FN
            var el = __composer();
            if(!el) return JSON.stringify({ok:false, error:'composer tidak ditemukan'});
            var text = $quoted;
            el.focus();
            var tag = (el.tagName || '').toLowerCase();
            if(tag === 'textarea' || tag === 'input'){
              var proto = tag === 'textarea'
                ? window.HTMLTextAreaElement.prototype
                : window.HTMLInputElement.prototype;
              var setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
              setter.call(el, text);
              el.dispatchEvent(new Event('input', {bubbles:true}));
              el.dispatchEvent(new Event('change', {bubbles:true}));
              return JSON.stringify({ok:true, how:'textarea'});
            }
            // contenteditable: select-all + insertText meniru ketikan user (React/Vue mendengarkan ini).
            var sel = window.getSelection();
            var range = document.createRange();
            range.selectNodeContents(el);
            sel.removeAllRanges();
            sel.addRange(range);
            var inserted = false;
            try { inserted = document.execCommand('insertText', false, text); } catch(e) {}
            if(!inserted){
              el.textContent = text;
            }
            el.dispatchEvent(new InputEvent('input', {bubbles:true, inputType:'insertText', data:text}));
            el.dispatchEvent(new Event('change', {bubbles:true}));
            return JSON.stringify({ok:true, how:'editable'});
          } catch(e) {
            return JSON.stringify({ok:false, error:String(e)});
          }
        })()
        """.trimIndent()
    }

    /** Klik tombol kirim. Hasil JSON: {"ok":bool,"error":"..."} — tidak pernah mengklik approve. */
    fun clickSend(): String = """
        (function(){
          try {
            $VISIBLE_FN
            var btns = Array.prototype.slice.call(document.querySelectorAll('button, [role="button"]'))
              .filter(__vis)
              .filter(function(b){ return !b.disabled && b.getAttribute('aria-disabled') !== 'true'; });
            function label(b){
              return ((b.getAttribute('aria-label') || '') + ' ' +
                      (b.getAttribute('title') || '') + ' ' +
                      (b.innerText || '')).toLowerCase();
            }
            // Kata approval sengaja TIDAK termasuk: tombol kirim hanya send/kirim/submit.
            var sendWords = ['send message','send','kirim pesan','kirim','submit'];
            var cand = btns.filter(function(b){
              if((b.getAttribute('type') || '').toLowerCase() === 'submit') return true;
              var l = label(b);
              return sendWords.some(function(w){ return l.indexOf(w) !== -1; });
            });
            if(!cand.length) return JSON.stringify({ok:false, error:'tombol kirim tidak ditemukan'});
            // Tombol kirim biasanya paling kanan-bawah dekat composer.
            cand.sort(function(a,b){
              var ra = a.getBoundingClientRect(), rb = b.getBoundingClientRect();
              return (rb.bottom + rb.right) - (ra.bottom + ra.right);
            });
            cand[0].click();
            return JSON.stringify({ok:true});
          } catch(e) {
            return JSON.stringify({ok:false, error:String(e)});
          }
        })()
    """.trimIndent()

    /**
     * Status slot. Hasil JSON: {"loaded":bool,"busy":bool,"reason":"...","title":"..."}
     * Sibuk = tombol stop/batal terlihat, spinner/aria-busy, atau teks indikator kerja.
     */
    fun status(): String = """
        (function(){
          try {
            $VISIBLE_FN
            var loaded = document.readyState === 'complete' || document.readyState === 'interactive';
            var busy = false, reason = '';
            var btns = Array.prototype.slice.call(document.querySelectorAll('button, [role="button"]'))
              .filter(__vis);
            for(var i=0;i<btns.length;i++){
              var l = ((btns[i].getAttribute('aria-label') || '') + ' ' +
                       (btns[i].innerText || '')).toLowerCase();
              if(l.indexOf('stop') !== -1 || l.indexOf('hentikan') !== -1 ||
                 l.indexOf('cancel') !== -1 || l.indexOf('batalkan') !== -1){
                busy = true; reason = 'tombol stop/batal terlihat'; break;
              }
            }
            if(!busy){
              var spin = document.querySelectorAll(
                '[aria-busy="true"], [role="progressbar"], .animate-spin, [class*="spinner"], [class*="loading"]'
              );
              for(var j=0;j<spin.length;j++){
                if(__vis(spin[j])){ busy = true; reason = 'indikator loading'; break; }
              }
            }
            if(!busy && document.body){
              var t = (document.body.innerText || '').slice(-3000).toLowerCase();
              var words = ['thinking','working on','generating','sedang berpikir','sedang bekerja','memproses'];
              for(var k=0;k<words.length;k++){
                if(t.indexOf(words[k]) !== -1){ busy = true; reason = 'teks: ' + words[k]; break; }
              }
            }
            return JSON.stringify({loaded:loaded, busy:busy, reason:reason, title:document.title || ''});
          } catch(e) {
            return JSON.stringify({loaded:false, busy:false, reason:'error: ' + String(e), title:''});
          }
        })()
    """.trimIndent()

    /**
     * Baca balasan assistant terakhir secara heuristik.
     * Hasil JSON: {"ok":bool,"text":"...","error":"..."}
     * Strategi: elemen pesan eksplisit dulu; fallback blok teks substansial terakhir
     * di luar nav/header/aside dan di luar area composer.
     */
    fun lastReply(): String = """
        (function(){
          try {
            $VISIBLE_FN
            $COMPOSER_FN
            var composer = __composer();
            function clean(s){ return (s || '').replace(/\n{3,}/g, '\n\n').trim(); }
            var explicit = Array.prototype.slice.call(document.querySelectorAll(
              '[data-message-author-role="assistant"], [data-role="assistant"], ' +
              '[class*="assistant-message"], [class*="AssistantMessage"], article'
            )).filter(__vis).filter(function(el){
              return clean(el.innerText).length >= 20;
            });
            if(explicit.length){
              var t = clean(explicit[explicit.length - 1].innerText);
              return JSON.stringify({ok:true, text:t.slice(0, 6000), how:'eksplisit'});
            }
            var blocks = Array.prototype.slice.call(
              document.querySelectorAll('main div, main p, [role="main"] div, [role="main"] p')
            ).filter(__vis).filter(function(el){
              if(el.closest('nav, header, aside, footer, form')) return false;
              if(composer && (el.contains(composer) || composer.contains(el))) return false;
              if(el.querySelector('textarea, [contenteditable="true"]')) return false;
              var txt = clean(el.innerText);
              if(txt.length < 40 || txt.length > 20000) return false;
              // Blok daun-ish: jangan ambil kontainer raksasa berisi seluruh percakapan.
              if(el.children.length > 30) return false;
              return true;
            });
            if(!blocks.length){
              return JSON.stringify({ok:false, error:'blok balasan tidak ditemukan'});
            }
            // Ambil blok substansial terakhir dalam urutan dokumen.
            var last = blocks[blocks.length - 1];
            return JSON.stringify({ok:true, text:clean(last.innerText).slice(0, 6000), how:'heuristik'});
          } catch(e) {
            return JSON.stringify({ok:false, error:String(e)});
          }
        })()
    """.trimIndent()

    /**
     * Pindai tombol approval yang terlihat. HANYA membaca label — tidak pernah mengklik.
     * Hasil JSON: {"items":["label — konteks", ...]}
     */
    fun scanApprovals(): String = """
        (function(){
          try {
            $VISIBLE_FN
            var words = ['approve','setujui','izinkan','allow','terima','accept','konfirmasi','confirm'];
            var items = [];
            var btns = Array.prototype.slice.call(document.querySelectorAll('button, [role="button"]'))
              .filter(__vis);
            for(var i=0;i<btns.length && items.length<10;i++){
              var label = ((btns[i].getAttribute('aria-label') || '') + ' ' +
                           (btns[i].innerText || '')).trim().replace(/\s+/g,' ');
              var low = label.toLowerCase();
              var hit = words.some(function(w){ return low.indexOf(w) !== -1; });
              if(!hit || label.length === 0) continue;
              var ctx = '';
              var p = btns[i].closest('div');
              if(p){
                ctx = (p.innerText || '').trim().replace(/\s+/g,' ').slice(0, 120);
              }
              items.push(label.slice(0, 60) + (ctx && ctx !== label ? ' — ' + ctx : ''));
            }
            return JSON.stringify({items:items});
          } catch(e) {
            return JSON.stringify({items:[], error:String(e)});
          }
        })()
    """.trimIndent()

    /**
     * Kartu izin yang terlihat: teks kartu + label tombol setujunya.
     * HANYA membaca; keputusan klik ada di Kotlin (kategori + pagar keras).
     * Hasil JSON: {"cards":[{"text":"...","button":"..."}]}
     */
    fun approvalCards(): String = """
        (function(){
          try {
            $VISIBLE_FN
            var words = ['approve','setujui','izinkan','allow','accept','terima','konfirmasi','confirm'];
            var denyWords = ['deny','tolak','reject','decline','batal'];
            var cards = [];
            var btns = Array.prototype.slice.call(document.querySelectorAll('button, [role="button"]'))
              .filter(__vis);
            for(var i=0;i<btns.length && cards.length<10;i++){
              var label = ((btns[i].getAttribute('aria-label') || '') + ' ' +
                           (btns[i].innerText || '')).trim().replace(/\s+/g,' ');
              var low = label.toLowerCase();
              if(!label) continue;
              if(denyWords.some(function(w){ return low.indexOf(w) !== -1; })) continue;
              if(!words.some(function(w){ return low.indexOf(w) !== -1; })) continue;
              // Naik ke kontainer kartu: leluhur terdekat dengan teks cukup tapi tidak raksasa.
              var card = btns[i], cardText = label;
              var el = btns[i].parentElement;
              for(var depth=0; el && depth<7; depth++){
                var t = (el.innerText || '').trim().replace(/\s+/g,' ');
                if(t.length >= 30 && t.length <= 2500){ card = el; cardText = t; }
                if(t.length > 2500) break;
                el = el.parentElement;
              }
              cards.push({text: cardText.slice(0, 1200), button: label.slice(0, 60)});
            }
            return JSON.stringify({cards:cards});
          } catch(e) {
            return JSON.stringify({cards:[], error:String(e)});
          }
        })()
    """.trimIndent()

    /**
     * Klik tombol setujui pada kartu yang teksnya mengandung needle.
     * Dipanggil Kotlin HANYA setelah kategori diizinkan user dan pagar keras lolos.
     */
    fun clickApproval(needle: String): String {
        val quoted = JSONObject.quote(needle.take(160))
        return """
        (function(){
          try {
            $VISIBLE_FN
            var needle = $quoted;
            var words = ['approve','setujui','izinkan','allow','accept','terima','konfirmasi','confirm'];
            var denyWords = ['deny','tolak','reject','decline','batal'];
            var btns = Array.prototype.slice.call(document.querySelectorAll('button, [role="button"]'))
              .filter(__vis);
            for(var i=0;i<btns.length;i++){
              var label = ((btns[i].getAttribute('aria-label') || '') + ' ' +
                           (btns[i].innerText || '')).trim().replace(/\s+/g,' ');
              var low = label.toLowerCase();
              if(!label) continue;
              if(denyWords.some(function(w){ return low.indexOf(w) !== -1; })) continue;
              if(!words.some(function(w){ return low.indexOf(w) !== -1; })) continue;
              var el = btns[i].parentElement, matched = false;
              for(var depth=0; el && depth<7; depth++){
                var t = (el.innerText || '').trim().replace(/\s+/g,' ');
                if(t.length <= 2500 && t.indexOf(needle) !== -1){ matched = true; break; }
                if(t.length > 2500) break;
                el = el.parentElement;
              }
              if(matched || label.indexOf(needle) !== -1){
                btns[i].click();
                return JSON.stringify({ok:true, button:label.slice(0,60)});
              }
            }
            return JSON.stringify({ok:false, error:'kartu tidak ditemukan lagi'});
          } catch(e) {
            return JSON.stringify({ok:false, error:String(e)});
          }
        })()
        """.trimIndent()
    }

    /**
     * Unduh blob:/data: dari dalam halaman (kredensial sesi slot ikut) lalu kirim
     * base64 berpotong ke bridge native MetaMuseDownload. Batas 64 MB.
     */
    fun fetchBlobToBridge(url: String, fileName: String): String {
        val quotedUrl = JSONObject.quote(url)
        val quotedName = JSONObject.quote(fileName)
        return """
        (function(){
          var url = $quotedUrl;
          var name = $quotedName;
          var bridge = window.MetaMuseDownload;
          if(!bridge){ return 'no-bridge'; }
          fetch(url, {credentials:'include'}).then(function(resp){
            if(!resp.ok) throw new Error('HTTP ' + resp.status);
            return resp.blob();
          }).then(function(blob){
            if(blob.size > 64*1024*1024){
              bridge.fail(name, 'File blob ' + Math.round(blob.size/1048576) + ' MB melebihi batas 64 MB');
              return null;
            }
            return blob.arrayBuffer().then(function(buf){
              var bytes = new Uint8Array(buf);
              bridge.start(name, blob.type || '', bytes.length);
              var CHUNK = 262144;
              for(var off=0; off<bytes.length; off+=CHUNK){
                var slice = bytes.subarray(off, Math.min(off+CHUNK, bytes.length));
                var bin = '';
                for(var i=0;i<slice.length;i+=8192){
                  bin += String.fromCharCode.apply(null, slice.subarray(i, Math.min(i+8192, slice.length)));
                }
                bridge.chunk(name, btoa(bin));
              }
              bridge.finish(name);
            });
          }).catch(function(e){
            try { bridge.fail(name, String(e)); } catch(_e) {}
          });
          return 'started';
        })()
        """.trimIndent()
    }

    /** Klik tombol tolak pada kartu yang teksnya mengandung needle. Hanya atas tap user. */
    fun clickDeny(needle: String): String {
        val quoted = JSONObject.quote(needle.take(160))
        return """
        (function(){
          try {
            $VISIBLE_FN
            var needle = $quoted;
            var denyWords = ['deny','tolak','reject','decline','batalkan','cancel'];
            var btns = Array.prototype.slice.call(document.querySelectorAll('button, [role="button"]'))
              .filter(__vis);
            for(var i=0;i<btns.length;i++){
              var label = ((btns[i].getAttribute('aria-label') || '') + ' ' +
                           (btns[i].innerText || '')).trim().replace(/\s+/g,' ');
              var low = label.toLowerCase();
              if(!label) continue;
              if(!denyWords.some(function(w){ return low.indexOf(w) !== -1; })) continue;
              var el = btns[i].parentElement, matched = false;
              for(var depth=0; el && depth<7; depth++){
                var t = (el.innerText || '').trim().replace(/\s+/g,' ');
                if(t.length <= 2500 && t.indexOf(needle) !== -1){ matched = true; break; }
                if(t.length > 2500) break;
                el = el.parentElement;
              }
              if(matched){
                btns[i].click();
                return JSON.stringify({ok:true, button:label.slice(0,60)});
              }
            }
            return JSON.stringify({ok:false, error:'tombol tolak tidak ditemukan'});
          } catch(e) {
            return JSON.stringify({ok:false, error:String(e)});
          }
        })()
        """.trimIndent()
    }
}
