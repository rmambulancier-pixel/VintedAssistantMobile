package fr.vintedassistant.mobile.ui.opla

import org.json.JSONObject

/**
 * Bêta « Remplir » d'Opla intégré, activée par l'utilisateur en connaissant le risque : l'article 17 des conditions
 * d'utilisation d'Opla interdit ce type d'outil sans son accord écrit. Scripts exécutés dans la page de vente d'Opla,
 * seulement quand l'utilisateur touche un bouton. Ils ne lisent ni mot de passe ni cookie, ne publient jamais et
 * n'envoient ni message ni offre : ils déposent les photos de la fiche, remplissent les champs vides du titre, de la
 * description et du prix, ou décrivent la structure du formulaire (sans les valeurs saisies).
 *
 * La page de vente d'Opla n'a pas pu être vue d'ici (elle demande d'être connecté) : les champs sont reconnus par
 * leur libellé, pas par une structure relevée. Le « Relevé » sert à ajuster ces règles.
 */
internal object OplaPageScripts {
    private const val HELPERS = """
      function vis(e){if(!e)return false;const r=e.getBoundingClientRect();const s=getComputedStyle(e);
        return r.width>0&&r.height>0&&s.visibility!=='hidden'&&s.display!=='none';}
      function labelOf(e){
        const parts=[];
        if(e.labels)for(const l of e.labels)parts.push(l.innerText||'');
        const lb=e.getAttribute('aria-labelledby');
        if(lb)lb.split(/\s+/).forEach(id=>{const x=document.getElementById(id);if(x)parts.push(x.innerText||'');});
        parts.push(e.getAttribute('aria-label')||'',e.getAttribute('placeholder')||'',e.getAttribute('name')||'',e.id||'');
        let p=e.parentElement;
        for(let i=0;i<3&&p;i++,p=p.parentElement){const t=(p.innerText||'').trim();if(t&&t.length<80){parts.push(t);break;}}
        return parts.join(' ').replace(/\s+/g,' ').trim().toLowerCase();
      }
      const SKIP=['hidden','file','checkbox','radio','submit','button','search','password','email','tel','range','color','date'];
      function fields(){return Array.from(document.querySelectorAll('input,textarea,[contenteditable="true"]'))
        .filter(e=>vis(e)&&!e.disabled&&!e.readOnly&&!SKIP.includes((e.type||'').toLowerCase()));}
      function valueOf(e){return e.isContentEditable?(e.innerText||'').trim():(e.value||'');}
    """

    /**
     * Remplit les champs encore vides : titre, description, prix. Un champ déjà rempli n'est pas touché (formulaire en
     * plusieurs étapes : « Remplir » à chaque étape). Renvoie pour chaque champ « filled », « kept » ou « missing »,
     * et le libellé du champ utilisé.
     */
    fun fill(title: String, description: String, price: String): String {
        val payload = JSONObject().put("title", title).put("description", description).put("price", price).toString()
        return """
        (function(p){
          $HELPERS
          const NOT_TITLE=/prix|price|€|recherch|search|marque|brand|taille|size|couleur|color|poids|weight|code|ville|adresse|quantit/;
          const all=fields();
          const used=new Set();
          function pick(list){const e=list.find(x=>!used.has(x));if(e)used.add(e);return e;}
          const texts=all.filter(e=>e.tagName==='INPUT');
          const areas=all.filter(e=>e.tagName==='TEXTAREA'||e.isContentEditable);
          let t=pick(texts.filter(e=>/titre|title|intitul|nom de l.article|nom du produit/.test(labelOf(e))&&!/recherch|search/.test(labelOf(e))));
          let d=pick(areas.filter(e=>/descri/.test(labelOf(e))));
          if(!d&&areas.length===1&&!used.has(areas[0])){d=areas[0];used.add(d);}
          let pr=pick(texts.filter(e=>/prix|price/.test(labelOf(e))&&!/livraison|frais|shipping|protection|achat|original/.test(labelOf(e))));
          if(!pr)pr=pick(texts.filter(e=>/€/.test(labelOf(e))&&(e.type==='number'||/decimal|numeric/.test(e.getAttribute('inputmode')||''))));
          if(!t){const c=texts.filter(e=>!used.has(e)&&(e.type||'text')==='text'&&!NOT_TITLE.test(labelOf(e)));if(c.length===1){t=c[0];used.add(t);}}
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
            if(document.activeElement===e){e.blur();}else{e.dispatchEvent(new FocusEvent('focusout',{bubbles:true}));}
            return v;
          }
          const r={page:location.pathname,fields:all.length};
          function run(key,e,v){
            if(!e){r[key]='missing';return;}
            r[key+'Label']=labelOf(e).slice(0,60);
            const cur=valueOf(e).trim();
            // Prix à « 0 » ou « 0,00 » par défaut : considéré comme vide.
            if(cur&&!(key==='price'&&/^0([.,]0*)?$/.test(cur))){r[key]='kept';return;}
            if(!v){r[key]='missing';return;}
            const w=setVal(e,v);r[key]='filled';if(w.length<v.length)r[key+'Cut']=w.length;
          }
          run('title',t,p.title);run('description',d,p.description);run('price',pr,p.price);
          return JSON.stringify(r);
        })($payload);
        """.trimIndent()
    }

    /**
     * Champ photo du formulaire de vente : jamais celui de la recherche par photo d'Opla (barre « Rechercher sur Opla »,
     * relevé du 8 décembre : les photos d'une fiche y sont parties et ont lancé une recherche).
     */
    private const val SELL_INPUT = """
      function sellInput(i){
        if(i.disabled||(i.accept&&!/image/.test(i.accept)))return false;
        if(i.closest('header,nav,[role="search"],form[role="search"]'))return false;
        let p=i.parentElement;
        for(let k=0;k<4&&p;k++,p=p.parentElement){if(/recherch|search/i.test((p.innerText||'')+' '+(p.getAttribute('aria-label')||'')))return false;}
        return /\/sell/.test(location.pathname);
      }
    """

    /**
     * Correction d'affichage des fenêtres de choix d'Opla (catégorie, marque, état). Relevés du 9 décembre : la fenêtre
     * blanche (`max-h-[80vh] flex-col`) mesure 0 px dans la WebView, on ne voit que le voile gris. Une hauteur en
     * « vh » n'y a rien changé (1.47.1) : les hauteurs en « vh » semblent valoir 0 ici. On donne donc, en pixels, 80 %
     * de la hauteur visible à toute fenêtre de ce type restée à hauteur nulle, à chaque apparition. Mise en page
     * seulement : rien n'est rempli ni lu.
     */
    val displayFix: String = """
        (function(){
          if(window.__etalFix)return 'déjà';window.__etalFix=true;
          function fix(){const h=Math.round(innerHeight*0.8);
            document.querySelectorAll('div.fixed.inset-0').forEach(o=>{Array.from(o.children).forEach(p=>{
              if(p.getBoundingClientRect().height<2&&p.scrollHeight>2){p.style.setProperty('max-height',h+'px','important');p.style.setProperty('height',h+'px','important');}});});}
          new MutationObserver(fix).observe(document.documentElement,{childList:true,subtree:true});
          addEventListener('resize',fix);fix();return 'ok';
        })();
    """.trimIndent()

    /** Ouvre le menu du formulaire dont le texte commence par [label] (« Catégorie Sélectionner »). */
    fun openPicker(label: String): String = """
        (function(l){
          const b=Array.from(document.querySelectorAll('button,[role="button"]')).find(x=>(x.innerText||'').replace(/\s+/g,' ').trim().toLowerCase().startsWith(l.toLowerCase()));
          if(!b)return 'absent';b.scrollIntoView({block:'center'});b.click();return 'ok';
        })(${JSONObject.quote(label)});
    """.trimIndent()

    /**
     * Dans la fenêtre de choix ouverte (la dernière couche `div.fixed.inset-0`), touche la première option dont le texte
     * correspond à un des motifs, dans l'ordre des motifs ; [firstIfNone] : sinon la première option. Renvoie
     * {ok, picked, options} (options : 30 premiers textes, pour le relevé).
     */
    fun pickOption(patterns: List<String>, firstIfNone: Boolean): String {
        val arr = org.json.JSONArray(patterns).toString()
        return """
        (function(pats,first){
          const layers=Array.from(document.querySelectorAll('div.fixed.inset-0'));const o=layers[layers.length-1];
          if(!o)return JSON.stringify({ok:false,why:'pas de fenêtre'});
          const els=Array.from(o.querySelectorAll('button,[role="option"],[role="radio"],li,label'))
            .filter(e=>!e.querySelector('button,[role="option"],[role="radio"],label'));
          const txt=e=>(e.innerText||e.getAttribute('aria-label')||'').replace(/\s+/g,' ').trim();
          const opts=els.map(txt).filter(t=>t&&!/^(fermer|retour|close|back)$/i.test(t));
          let hit=null;
          for(const p of pats){const re=new RegExp(p,'i');hit=els.find(e=>{const t=txt(e);return t&&re.test(t)&&!/^(fermer|retour)$/i.test(t);});if(hit)break;}
          if(!hit&&first)hit=els.find(e=>{const t=txt(e);return t&&!/^(fermer|retour|close|back|rechercher)/i.test(t);});
          if(!hit)return JSON.stringify({ok:false,why:'option absente',options:opts.slice(0,30)});
          const picked=txt(hit);hit.click();
          return JSON.stringify({ok:true,picked:picked.slice(0,60),options:opts.slice(0,30)});
        })($arr,$firstIfNone);
        """.trimIndent()
    }

    /** Après un choix : fenêtre encore ouverte ? Valide si un bouton de validation existe, sinon la ferme. */
    val settlePicker: String = """
        (function(){
          const layers=Array.from(document.querySelectorAll('div.fixed.inset-0'));const o=layers[layers.length-1];
          if(!o)return 'fermée';
          const btn=Array.from(o.querySelectorAll('button')).find(b=>/^(valider|enregistrer|ok|confirmer|termin[ée]|appliquer)$/i.test((b.innerText||'').trim()));
          if(btn){btn.click();return 'validée';}
          return 'ouverte';
        })();
    """.trimIndent()

    /** Ferme la fenêtre de choix ouverte (bouton « Fermer », sinon touche Échap). */
    val closePicker: String = """
        (function(){
          const layers=Array.from(document.querySelectorAll('div.fixed.inset-0'));const o=layers[layers.length-1];
          if(!o)return 'fermée';
          const b=Array.from(o.querySelectorAll('button')).find(x=>/fermer|close/i.test((x.getAttribute('aria-label')||'')+' '+(x.innerText||'')));
          if(b){b.click();return 'bouton';}
          document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));return 'échap';
        })();
    """.trimIndent()

    /** Valeur actuelle du champ prix, lue après le remplissage pour vérifier qu'Opla l'a gardée. */
    val priceValue: String = """
        (function(){
          $HELPERS
          const e=fields().find(x=>x.tagName==='INPUT'&&/prix|price/.test(labelOf(x)));
          return e?String(e.value||''):'absent';
        })();
    """.trimIndent()

    /** Nombre de photos choisies affichées dans le formulaire (aperçus blob: ou data:), et de champs fichier. */
    val photoState: String = """
        (function(){
          $SELL_INPUT
          const shown=Array.from(document.querySelectorAll('img')).filter(i=>/^(blob|data):/.test(i.src||'')).length;
          const inputs=Array.from(document.querySelectorAll('input[type="file"]')).filter(sellInput).length;
          return JSON.stringify({shown:shown,inputs:inputs});
        })();
    """.trimIndent()

    /** Ajoute une photo (JPEG en base64) à la liste à déposer dans le formulaire. */
    fun stagePhoto(base64: String, first: Boolean): String =
        (if (first) "window.__etalPhotos=[];" else "") + "window.__etalPhotos.push(" + JSONObject.quote(base64) + ");String(window.__etalPhotos.length);"

    /**
     * Dépose les photos préparées dans le champ fichier du formulaire, comme un glisser-déposer : le navigateur n'ouvre
     * pas le sélecteur de fichiers sans un vrai toucher dans la page (constaté sur Vinted le 19 novembre). Renvoie le
     * nombre de photos déposées, ou « absent ».
     */
    val dropPhotos: String = """
        (function(){
          $SELL_INPUT
          const list=window.__etalPhotos||[];if(!list.length)return 'vide';
          const inp=Array.from(document.querySelectorAll('input[type="file"]')).find(sellInput);
          if(!inp)return 'absent';
          const dt=new DataTransfer();
          list.forEach((b,i)=>{const bin=atob(b);const a=new Uint8Array(bin.length);for(let k=0;k<bin.length;k++)a[k]=bin.charCodeAt(k);
            dt.items.add(new File([a],'photo-'+(i+1)+'.jpg',{type:'image/jpeg',lastModified:Date.now()}));});
          inp.files=dt.files;
          inp.dispatchEvent(new Event('input',{bubbles:true}));
          inp.dispatchEvent(new Event('change',{bubbles:true}));
          window.__etalPhotos=[];
          return String(dt.files.length);
        })();
    """.trimIndent()

    /**
     * Relevé de la page pour ajuster le remplissage : titres, champs (type, nom, libellé, rempli ou non, jamais la
     * valeur), champs fichier, aperçus de photos, boutons visibles.
     */
    val survey: String = """
        (function(){
          $HELPERS
          const out={page:location.pathname,headings:[],fields:[],buttons:[]};
          document.querySelectorAll('h1,h2,h3,legend').forEach(h=>{const t=(h.innerText||'').trim();if(t&&out.headings.length<15)out.headings.push(t.slice(0,60));});
          Array.from(document.querySelectorAll('input,textarea,select,[contenteditable="true"],[role="combobox"],[role="listbox"],[role="radiogroup"]')).slice(0,60).forEach(e=>{
            const t=(e.type||'').toLowerCase();
            out.fields.push({tag:e.tagName.toLowerCase(),type:t,role:e.getAttribute('role')||'',name:(e.name||'').slice(0,40),id:(e.id||'').slice(0,40),
              label:(t==='password'?'':labelOf(e)).slice(0,80),visible:vis(e),max:e.maxLength>0?e.maxLength:null,
              mode:e.getAttribute('inputmode')||'',accept:e.getAttribute('accept')||'',multiple:!!e.multiple,filled:!!String(e.value||'').length});
          });
          out.photosShown=Array.from(document.querySelectorAll('img')).filter(i=>/^(blob|data):/.test(i.src||'')).length;
          // Fenêtres par-dessus la page (choix de catégorie…) : où elles sont, si elles se voient. Relevé du 9 décembre :
          // la page se grise et rien ne s'affiche.
          out.viewport={w:innerWidth,h:innerHeight,vv:window.visualViewport?Math.round(visualViewport.height):null,scroll:Math.round(scrollY)};
          out.layers=Array.from(document.querySelectorAll('body *')).filter(e=>{const st=getComputedStyle(e);
              return (st.position==='fixed'||e.getAttribute('role')==='dialog'||e.tagName==='DIALOG')&&e.getBoundingClientRect().width>0;})
            .slice(0,12).map(e=>{const st=getComputedStyle(e);const r=e.getBoundingClientRect();
              return {tag:e.tagName.toLowerCase(),role:e.getAttribute('role')||'',open:e.open===true,
                x:Math.round(r.left),y:Math.round(r.top),w:Math.round(r.width),h:Math.round(r.height),
                z:st.zIndex,op:st.opacity,vis:st.visibility,tr:st.transform==='none'?'':st.transform.slice(0,40),
                ov:st.overflowY,text:(e.innerText||'').replace(/\s+/g,' ').trim().slice(0,50)};});
          out.active=document.activeElement?document.activeElement.tagName.toLowerCase():'';
          // Choix de catégorie présent et « visible » pour la page mais grisé à l'écran (relevés du 9 décembre) :
          // état de chaque élément entre un choix de la liste et la page, et animations en cours.
          const pick=Array.from(document.querySelectorAll('button,[role="button"],li,a')).find(b=>/^(femmes|hommes|culture et loisirs)$/i.test((b.innerText||'').trim()));
          out.chain=[];
          for(let e=pick;e&&e!==document.body&&out.chain.length<14;e=e.parentElement){const st=getComputedStyle(e);const r=e.getBoundingClientRect();
            out.chain.push({tag:e.tagName.toLowerCase(),cls:String(e.className||'').slice(0,60),x:Math.round(r.left),y:Math.round(r.top),w:Math.round(r.width),h:Math.round(r.height),
              op:st.opacity,vis:st.visibility,dis:st.display,pos:st.position,z:st.zIndex,tr:st.transform==='none'?'':st.transform.slice(0,40),
              an:st.animationName==='none'?'':st.animationName+' '+st.animationPlayState,tn:st.transitionProperty==='all'&&st.transitionDuration==='0s'?'':(st.transitionProperty+' '+st.transitionDuration).slice(0,40),
              bg:st.backgroundColor,bf:(st.backdropFilter||st.webkitBackdropFilter||'none').slice(0,30),f:st.filter==='none'?'':st.filter.slice(0,30),clip:st.clipPath==='none'?'':st.clipPath.slice(0,30)});}
          try{out.anims=document.getAnimations().slice(0,10).map(a=>({name:a.animationName||a.transitionProperty||a.id||'',state:a.playState,t:a.currentTime==null?null:Math.round(a.currentTime),
            target:a.effect&&a.effect.target?a.effect.target.tagName.toLowerCase()+'.'+String(a.effect.target.className||'').slice(0,30):''}));}catch(x){out.anims='erreur';}
          if(pick){const r=pick.getBoundingClientRect();const top=document.elementFromPoint(r.left+r.width/2,r.top+r.height/2);
            out.hit=top?(top===pick||pick.contains(top)?'le choix':top.tagName.toLowerCase()+'.'+String(top.className||'').slice(0,50)):'rien';}
          out.buttons=Array.from(document.querySelectorAll('button,[role="button"]')).filter(vis)
            .map(b=>(b.innerText||b.getAttribute('aria-label')||'').replace(/\s+/g,' ').trim().slice(0,30)).filter(Boolean).slice(0,30);
          return JSON.stringify(out);
        })();
    """.trimIndent()
}
