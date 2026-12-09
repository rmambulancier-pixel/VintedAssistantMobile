package fr.vintedassistant.mobile.ui.web

/**
 * Relevé de l'affichage d'une page intégrée, commun à Vinted et Opla : écran et clavier, couches par-dessus la page
 * (fenêtres, menus, voiles), ce qui est réellement sous le doigt au centre de chaque couche, animations en cours,
 * élément actif. Aucune valeur saisie n'est lue.
 */
object WebDiagScripts {
    val display: String = """
        (function(){
          const out={url:location.pathname,title:document.title.slice(0,80),ready:document.readyState,
            viewport:{w:innerWidth,h:innerHeight,vv:window.visualViewport?Math.round(visualViewport.height):null,scroll:Math.round(scrollY),doc:document.documentElement.scrollHeight,dpr:devicePixelRatio},
            active:document.activeElement?document.activeElement.tagName.toLowerCase()+(document.activeElement.id?'#'+document.activeElement.id:''):'',
            bodyOverflow:getComputedStyle(document.body).overflow,reducedMotion:matchMedia('(prefers-reduced-motion: reduce)').matches};
          function desc(e){if(!e)return 'rien';return e.tagName.toLowerCase()+(e.id?'#'+e.id:'')+(typeof e.className==='string'&&e.className?'.'+e.className.trim().split(/\s+/).slice(0,3).join('.'):'');}
          function style(e){const st=getComputedStyle(e);const r=e.getBoundingClientRect();
            return {el:desc(e).slice(0,80),x:Math.round(r.left),y:Math.round(r.top),w:Math.round(r.width),h:Math.round(r.height),
              pos:st.position,z:st.zIndex,op:st.opacity,vis:st.visibility,dis:st.display,
              tr:st.transform==='none'?'':st.transform.slice(0,50),bg:st.backgroundColor,
              bf:(st.backdropFilter||st.webkitBackdropFilter||'none')==='none'?'':(st.backdropFilter||st.webkitBackdropFilter).slice(0,30),
              f:st.filter==='none'?'':st.filter.slice(0,30),clip:st.clipPath==='none'?'':st.clipPath.slice(0,30),
              an:st.animationName==='none'?'':st.animationName+' '+st.animationPlayState,pe:st.pointerEvents,
              text:(e.innerText||'').replace(/\s+/g,' ').trim().slice(0,60)};}
          const layers=Array.from(document.querySelectorAll('body *')).filter(e=>{const st=getComputedStyle(e);
            return (st.position==='fixed'||st.position==='sticky'||e.getAttribute('role')==='dialog'||e.tagName==='DIALOG'||e.getAttribute('aria-modal')==='true')&&e.getBoundingClientRect().width>0;}).slice(0,15);
          out.layers=layers.map(e=>{const s=style(e);const r=e.getBoundingClientRect();
            const top=document.elementFromPoint(Math.min(innerWidth-1,Math.max(0,r.left+r.width/2)),Math.min(innerHeight-1,Math.max(0,r.top+Math.min(r.height,innerHeight)/2)));
            s.hit=top?(top===e||e.contains(top)?'dedans : '+desc(top).slice(0,60):'cachée par '+desc(top).slice(0,60)):'rien';
            // Descendants qui ne se voient pas alors qu'ils ont une taille : opacité nulle, déplacés hors écran, masqués.
            s.hidden=Array.from(e.querySelectorAll('*')).filter(c=>{const st=getComputedStyle(c);const r=c.getBoundingClientRect();
              return r.width>0&&r.height>0&&(st.opacity==='0'||st.visibility==='hidden'||r.top>innerHeight||r.bottom<0||r.left>innerWidth||r.right<0);})
              .slice(0,6).map(style);
            return s;});
          out.center=desc(document.elementFromPoint(innerWidth/2,innerHeight/2)).slice(0,80);
          try{out.anims=document.getAnimations().slice(0,15).map(a=>({name:a.animationName||a.transitionProperty||a.id||'',state:a.playState,
            t:a.currentTime==null?null:Math.round(a.currentTime),target:a.effect&&a.effect.target?desc(a.effect.target).slice(0,60):''}));}catch(x){out.anims='erreur';}
          return JSON.stringify(out);
        })();
    """.trimIndent()
}
