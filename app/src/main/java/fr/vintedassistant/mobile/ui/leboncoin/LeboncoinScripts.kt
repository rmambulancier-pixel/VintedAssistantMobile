package fr.vintedassistant.mobile.ui.leboncoin

import org.json.JSONObject

/**
 * Scripts lancés dans la page de dépôt d'annonce de Leboncoin, ouverte et connectée par l'utilisateur.
 * Ils remplissent les champs présents à l'étape affichée, sans jamais cliquer sur « Continuer » ni « Publier »,
 * sans lire d'autre page ni de message. Le formulaire de Leboncoin n'a pas été relevé : les champs sont cherchés
 * par leur libellé, et le diagnostic décrit la page (sans aucune valeur saisie) pour ajuster les règles.
 */
object LeboncoinScripts {
    /** Outils communs : visibilité, libellé d'un champ, saisie compatible React. */
    private const val COMMON = """
      const vis=e=>{if(!e)return false;const r=e.getBoundingClientRect();const s=getComputedStyle(e);
        return r.width>0&&r.height>0&&s.visibility!=='hidden'&&s.display!=='none';};
      const norm=t=>(t||'').normalize('NFD').replace(/[̀-ͯ]/g,'').toLowerCase().replace(/\s+/g,' ').trim();
      const labelOf=e=>{
        const parts=[];
        if(e.id){const l=document.querySelector('label[for="'+CSS.escape(e.id)+'"]');if(l)parts.push(l.innerText);}
        const by=e.getAttribute('aria-labelledby');
        if(by)by.split(' ').forEach(i=>{const x=document.getElementById(i);if(x)parts.push(x.innerText);});
        const wrap=e.closest('label');if(wrap)parts.push(wrap.innerText);
        parts.push(e.getAttribute('aria-label')||'',e.placeholder||'',e.name||'',e.id||'',e.getAttribute('data-qa-id')||'',e.getAttribute('data-testid')||'');
        return norm(parts.join(' | '));
      };
      const inSearch=e=>!!e.closest('header,[role="search"],nav')||e.type==='search';
      const fields=()=>Array.from(document.querySelectorAll('input,textarea,select')).filter(e=>vis(e)&&!e.disabled&&!inSearch(e)&&!['hidden','file','checkbox','radio','submit','button'].includes(e.type));
      const put=(e,v)=>{
        const proto=e.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
        const setter=Object.getOwnPropertyDescriptor(proto,'value').set;
        e.focus();
        setter.call(e,v);
        e.dispatchEvent(new InputEvent('input',{bubbles:true,data:v,inputType:'insertText'}));
        e.dispatchEvent(new Event('change',{bubbles:true}));
        e.blur();
        return e.value===v?'ok':'différent : '+String(e.value).slice(0,40);
      };
    """

    /**
     * Remplit l'étape affichée : titre, description, prix, état « Neuf » s'il est proposé. Un champ qui a déjà
     * la bonne valeur n'est pas retouché. Renvoie un JSON : résultat par champ et libellés des champs vus.
     */
    fun fill(title: String, description: String, price: Long): String {
        val t = JSONObject.quote(title)
        val d = JSONObject.quote(description)
        return """
        (function(t,d,p){
          $COMMON
          const out={};const list=fields();
          out.seen=list.map(e=>e.tagName.toLowerCase()+':'+labelOf(e).slice(0,60));
          const pick=(re,tag)=>list.find(e=>(!tag||e.tagName===tag)&&re.test(labelOf(e)));
          const title=pick(/titre|subject|title/,'INPUT');
          if(title){let v=t;const mx=title.maxLength;if(mx>0&&v.length>mx){v=v.slice(0,mx+1);const i=v.lastIndexOf(' ');v=(i>mx/2?v.slice(0,i):v.slice(0,mx)).trim();}out.title=title.value===v?'déjà':put(title,v);if(v.length<t.length)out.titleCut=title.maxLength;}
          const desc=pick(/description|body|texte/,'TEXTAREA')||(list.filter(e=>e.tagName==='TEXTAREA').length===1?list.find(e=>e.tagName==='TEXTAREA'):null);
          if(desc){const v=desc.maxLength>0?d.slice(0,desc.maxLength):d;out.description=desc.value===v?'déjà':put(desc,v);}
          const price=pick(/prix|price/,'INPUT');
          if(price){out.price=(price.value||'').replace(/\D/g,'')===String(p)?'déjà':put(price,String(p));out.priceShown=price.value;}
          // État : l'option « Neuf » (bouton, case ou carte) si elle est affichée.
          const opts=Array.from(document.querySelectorAll('button,[role="radio"],[role="option"],label,li')).filter(e=>vis(e)&&/^(etat )?neuf$/.test(norm(e.innerText)));
          if(opts.length){
            const o=opts[0];
            const on=o.getAttribute('aria-checked')==='true'||o.getAttribute('aria-pressed')==='true'||o.getAttribute('aria-selected')==='true'||
              (o.tagName==='LABEL'&&o.control&&o.control.checked);
            if(on)out.condition='déjà';else{o.click();out.condition='cliqué';}
          }
          return JSON.stringify(out);
        })($t,$d,$price);
        """.trimIndent()
    }

    /**
     * Mise en page seulement : certaines pages (connexion) centrent leur contenu sur la hauteur de l'écran sans
     * défilement ; dans la fenêtre intégrée, plus basse, le haut du formulaire sort de l'écran (page blanche).
     * Les conteneurs qui coupent ou centrent le premier champ sont rendus défilables et alignés en haut.
     * Ne touche à aucun champ, aucun bouton, aucune donnée. Renvoie le décalage corrigé.
     */
    val fixLayout: String = """
        (function(){
          const f=document.querySelector('input:not([type=hidden]):not([type=checkbox]):not([type=radio]),textarea')||document.querySelector('h1,h2');if(!f)return 'rien';
          const before=Math.round(f.getBoundingClientRect().top);
          if(before>=0)return 'ok';
          document.documentElement.style.setProperty('overflow','auto','important');
          document.body.style.setProperty('overflow','auto','important');
          let n=f.parentElement,changed=0;
          while(n&&n!==document.documentElement){
            const s=getComputedStyle(n);
            if(s.display.includes('flex')&&(s.justifyContent==='center'||s.alignItems==='center')&&s.flexDirection.startsWith('column')){n.style.setProperty('justify-content','flex-start','important');changed++;}
            if(s.overflow==='hidden'||s.overflowY==='hidden'){n.style.setProperty('overflow-y','auto','important');changed++;}
            if(s.position==='fixed'&&parseFloat(s.top)<=0){n.style.setProperty('overflow-y','auto','important');changed++;}
            if(n.style.height===''&&/100(d|s|l)?vh/.test(n.getAttribute('class')||'')){n.style.setProperty('height','auto','important');n.style.setProperty('min-height','100%','important');changed++;}
            n=n.parentElement;
          }
          f.scrollIntoView({block:'center'});
          return before+' -> '+Math.round(f.getBoundingClientRect().top)+' ('+changed+')';
        })();
    """.trimIndent()

    /** Nombre de champ « fichier » acceptant des images à cette étape (0 : pas d'étape photos). */
    val photoInputs: String = "(function(){return String(Array.from(document.querySelectorAll('input[type=\"file\"]'))" +
        ".filter(i=>!i.disabled&&(!i.accept||/image/.test(i.accept))).length);})();"

    /** Images locales affichées (aperçus des photos ajoutées). */
    val photoCount: String = "(function(){return String(Array.from(document.querySelectorAll('img'))" +
        ".filter(i=>/^(blob|data):/.test(i.src||'')&&i.getBoundingClientRect().width>0).length);})();"

    /**
     * Portrait de l'étape affichée, sans aucune valeur saisie : adresse, titres, champs (type, nom, libellé,
     * longueur maximale), boutons. À transmettre pour ajuster le remplissage.
     */
    val diagnostic: String = """
        (function(){
          $COMMON
          const o={path:location.pathname,headings:Array.from(document.querySelectorAll('h1,h2,h3,legend')).filter(vis).map(h=>h.innerText.trim().slice(0,80)).slice(0,15)};
          o.fields=fields().map(e=>({tag:e.tagName.toLowerCase(),type:e.type||'',name:e.name||'',id:e.id||'',label:labelOf(e).slice(0,100),
            max:e.maxLength>0?e.maxLength:null,filled:!!e.value,required:!!e.required}));
          o.files=Array.from(document.querySelectorAll('input[type="file"]')).map(i=>({accept:i.accept||'',multiple:!!i.multiple,disabled:!!i.disabled}));
          o.buttons=Array.from(document.querySelectorAll('button,[role="button"],[role="radio"]')).filter(vis).map(b=>norm(b.innerText||b.getAttribute('aria-label')).slice(0,40)).filter(x=>x).slice(0,40);
          o.captcha=!!document.querySelector('iframe[src*="captcha"]');
          // Rendu : page présente mais invisible ? Opacité, ce qui recouvre le premier champ, taille de la fenêtre.
          const f0=fields()[0];
          if(f0){const r=f0.getBoundingClientRect();let op=1,n=f0;while(n&&n.nodeType===1){op=Math.min(op,parseFloat(getComputedStyle(n).opacity)||0);n=n.parentElement;}
            const top=document.elementFromPoint(r.left+r.width/2,r.top+r.height/2);
            o.render={rect:[Math.round(r.left),Math.round(r.top),Math.round(r.width),Math.round(r.height)],minOpacity:op,
              cover:top?(top.tagName.toLowerCase()+'.'+String(top.className||'').slice(0,60)):'rien',same:top===f0,
              color:getComputedStyle(f0).color,bodyBg:getComputedStyle(document.body).backgroundColor};}
          o.view=[innerWidth,innerHeight,Math.round(scrollY),document.documentElement.scrollHeight];
          o.htmlClass=String(document.documentElement.className||'').slice(0,80);
          o.title=document.title.slice(0,80);o.textLength=(document.body&&document.body.innerText||'').length;
          o.frames=Array.from(document.querySelectorAll('iframe')).map(f=>{try{return new URL(f.src).host}catch(x){return ''}}).filter(x=>x).slice(0,8);
          return JSON.stringify(o);
        })();
    """.trimIndent()
}
