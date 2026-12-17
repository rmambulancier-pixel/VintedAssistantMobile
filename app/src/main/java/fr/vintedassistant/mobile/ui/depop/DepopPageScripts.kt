package fr.vintedassistant.mobile.ui.depop

import org.json.JSONObject

/**
 * Bêta « Remplir » de Depop intégré, activée par l'utilisateur après l'avertissement : les conditions de Depop
 * interdisent les robots et l'accès automatisé non autorisés. Scripts exécutés dans la page de vente, seulement quand
 * l'utilisateur touche un bouton. Ils ne lisent ni mot de passe ni cookie, ne publient jamais et n'envoient ni message
 * ni offre : ils déposent les photos de la fiche, remplissent la description et le prix s'ils sont vides, ou décrivent
 * la structure du formulaire (sans les valeurs saisies).
 *
 * Le formulaire de Depop n'a pas pu être vu d'ici (il demande d'être connecté) : les champs sont reconnus par leur
 * libellé (anglais ou français), pas par une structure relevée. Le « Relevé » sert à ajuster ces règles.
 */
internal object DepopPageScripts {
    private const val HELPERS = """
      function vis(e){if(!e)return false;const r=e.getBoundingClientRect();const s=getComputedStyle(e);
        return r.width>0&&r.height>0&&s.visibility!=='hidden'&&s.display!=='none';}
      function labelOf(e){
        const parts=[];
        if(e.labels)for(const l of e.labels)parts.push(l.innerText||'');
        const lb=e.getAttribute('aria-labelledby');
        if(lb)lb.split(/\s+/).forEach(id=>{const x=document.getElementById(id);if(x)parts.push(x.innerText||'');});
        parts.push(e.getAttribute('aria-label')||'',e.getAttribute('placeholder')||'',e.getAttribute('name')||'',e.id||'',e.getAttribute('data-testid')||'');
        let p=e.parentElement;
        for(let i=0;i<3&&p;i++,p=p.parentElement){const t=(p.innerText||'').trim();if(t&&t.length<80){parts.push(t);break;}}
        return parts.join(' ').replace(/\s+/g,' ').trim().toLowerCase();
      }
      const SKIP=['hidden','file','checkbox','radio','submit','button','search','password','email','tel','range','color','date'];
      function fields(){return Array.from(document.querySelectorAll('input,textarea,[contenteditable="true"]'))
        .filter(e=>vis(e)&&!e.disabled&&!e.readOnly&&!SKIP.includes((e.type||'').toLowerCase()));}
      function valueOf(e){return e.isContentEditable?(e.innerText||'').trim():(e.value||'');}
      function sellPage(){return /\/products\/(create|.*\/edit)|sellinghub/.test(location.pathname);}
    """

    /** Remplit la description et le prix s'ils sont vides. Renvoie pour chacun « filled », « kept » ou « missing ». */
    fun fill(description: String, price: String): String {
        val payload = JSONObject().put("description", description).put("price", price).toString()
        return """
        (function(p){
          $HELPERS
          if(!sellPage())return JSON.stringify({page:location.pathname,notSell:true});
          const all=fields();
          const areas=all.filter(e=>e.tagName==='TEXTAREA'||e.isContentEditable);
          const inputs=all.filter(e=>e.tagName==='INPUT');
          let d=areas.find(e=>/descri/.test(labelOf(e)));
          if(!d&&areas.length===1)d=areas[0];
          let pr=inputs.find(e=>/price|prix/.test(labelOf(e))&&!/shipping|livraison|postage|envoi|original|discount|remise/.test(labelOf(e)));
          if(!pr)pr=inputs.find(e=>/[£€$]/.test(labelOf(e))&&(e.type==='number'||/decimal|numeric/.test(e.getAttribute('inputmode')||'')));
          function setVal(e,v){
            if(e.isContentEditable){
              e.focus();document.getSelection().selectAllChildren(e);document.execCommand('insertText',false,v);
            }else{
              const ml=e.maxLength;if(ml>0&&v.length>ml)v=v.slice(0,ml);
              const proto=e.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
              Object.getOwnPropertyDescriptor(proto,'value').set.call(e,v);
              e.dispatchEvent(new Event('input',{bubbles:true}));
              e.dispatchEvent(new Event('change',{bubbles:true}));
            }
            e.dispatchEvent(new FocusEvent('focusout',{bubbles:true}));
            return v;
          }
          const r={page:location.pathname,fields:all.length};
          function run(key,e,v){
            if(!e){r[key]='missing';return;}
            r[key+'Label']=labelOf(e).slice(0,60);
            const cur=valueOf(e).trim();
            if(cur&&!(key==='price'&&/^0([.,]0*)?$/.test(cur))){r[key]='kept';return;}
            const w=setVal(e,v);r[key]='filled';if(w.length<v.length)r[key+'Cut']=w.length;
          }
          run('description',d,p.description);run('price',pr,p.price);
          return JSON.stringify(r);
        })($payload);
        """.trimIndent()
    }

    /** Nombre de photos affichées (aperçus blob: ou data:) et de champs photo du formulaire. */
    val photoState: String = """
        (function(){
          $HELPERS
          const shown=Array.from(document.querySelectorAll('img')).filter(i=>/^(blob|data):/.test(i.src||'')).length;
          const inputs=sellPage()?Array.from(document.querySelectorAll('input[type="file"]')).filter(i=>!i.disabled&&(!i.accept||/image/.test(i.accept))).length:0;
          return JSON.stringify({shown:shown,inputs:inputs});
        })();
    """.trimIndent()

    fun stagePhoto(base64: String, first: Boolean): String =
        (if (first) "window.__etalPhotos=[];" else "") + "window.__etalPhotos.push(" + JSONObject.quote(base64) + ");String(window.__etalPhotos.length);"

    /** Dépose les photos préparées dans le champ photo, comme un glisser-déposer. Renvoie le nombre, ou « absent ». */
    val dropPhotos: String = """
        (function(){
          $HELPERS
          const list=window.__etalPhotos||[];if(!list.length)return 'vide';
          if(!sellPage())return 'absent';
          const inp=Array.from(document.querySelectorAll('input[type="file"]')).find(i=>!i.disabled&&(!i.accept||/image/.test(i.accept)));
          if(!inp)return 'absent';
          const dt=new DataTransfer();
          list.slice(0,inp.multiple?list.length:1).forEach((b,i)=>{const bin=atob(b);const a=new Uint8Array(bin.length);for(let k=0;k<bin.length;k++)a[k]=bin.charCodeAt(k);
            dt.items.add(new File([a],'photo-'+(i+1)+'.jpg',{type:'image/jpeg',lastModified:Date.now()}));});
          inp.files=dt.files;
          inp.dispatchEvent(new Event('input',{bubbles:true}));
          inp.dispatchEvent(new Event('change',{bubbles:true}));
          window.__etalPhotos=[];
          return String(dt.files.length);
        })();
    """.trimIndent()

    /** Relevé de la page : titres, champs (jamais leur valeur), champs photo, boutons visibles. */
    val survey: String = """
        (function(){
          $HELPERS
          const out={page:location.pathname,sell:sellPage(),headings:[],fields:[],buttons:[]};
          document.querySelectorAll('h1,h2,h3,legend,label').forEach(h=>{const t=(h.innerText||'').trim();if(t&&out.headings.length<25)out.headings.push(t.slice(0,60));});
          Array.from(document.querySelectorAll('input,textarea,select,[contenteditable="true"],[role="combobox"],[role="listbox"],[role="radiogroup"]')).slice(0,60).forEach(e=>{
            const t=(e.type||'').toLowerCase();
            out.fields.push({tag:e.tagName.toLowerCase(),type:t,role:e.getAttribute('role')||'',name:(e.name||'').slice(0,40),id:(e.id||'').slice(0,40),
              testid:(e.getAttribute('data-testid')||'').slice(0,40),label:(t==='password'?'':labelOf(e)).slice(0,80),visible:vis(e),
              max:e.maxLength>0?e.maxLength:null,mode:e.getAttribute('inputmode')||'',accept:e.getAttribute('accept')||'',multiple:!!e.multiple,
              filled:!!String(e.value||'').length});
          });
          out.photosShown=Array.from(document.querySelectorAll('img')).filter(i=>/^(blob|data):/.test(i.src||'')).length;
          out.buttons=Array.from(document.querySelectorAll('button,[role="button"]')).filter(vis)
            .map(b=>(b.innerText||b.getAttribute('aria-label')||'').replace(/\s+/g,' ').trim().slice(0,30)).filter(Boolean).slice(0,40);
          return JSON.stringify(out);
        })();
    """.trimIndent()
}
