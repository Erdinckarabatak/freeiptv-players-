(function () {
  var selector = 'button:not([disabled]),input:not([disabled]),select,textarea,a[href],[onclick],[tabindex="0"]';
  function scope() {
    return ['modalRoot','vodPlayer','profileScreen'].map(function(id){return document.getElementById(id);}).find(function(el){
      return el && el.getClientRects().length && (el.id !== 'modalRoot' || el.firstElementChild) &&
        (el.id !== 'vodPlayer' || el.classList.contains('open'));
    }) || document.body;
  }
  function controls() {
    return Array.from(scope().querySelectorAll(selector)).filter(function(el){
      var r=el.getBoundingClientRect();
      return r.width && r.height && getComputedStyle(el).visibility !== 'hidden';
    });
  }
  function focus(el) {
    if (!el) return;
    if(el.tabIndex < 0) el.tabIndex=0;
    el.focus();
    el.scrollIntoView({block:'nearest',inline:'nearest'});
  }
  function restore() {
    var elements=controls();
    if(elements.indexOf(document.activeElement)<0) focus(elements[0]);
  }
  new MutationObserver(restore).observe(document.body,{childList:true,subtree:true});
  restore();
  window.addEventListener('keydown',function(e){
    var el=document.activeElement, key=e.keyCode;
    if(key===10009 || key===27){
      e.preventDefault(); e.stopImmediatePropagation();
      var modal=document.getElementById('modalRoot');
      if(modal.firstElementChild) modal.textContent='';
      else if(document.getElementById('vodPlayer').classList.contains('open')) closeVod();
      else if(document.fullscreenElement) document.exitFullscreen();
      else if(scope().id !== 'profileScreen') openProfileScreen();
      else if(window.tizen && confirm("Freeiptv kapatılsın mı?")) tizen.application.getCurrentApplication().exit();
      restore();return;
    }
    if(key===13 && el && !/^(BUTTON|INPUT|SELECT|TEXTAREA|A)$/.test(el.tagName) && el.hasAttribute('onclick')){
      e.preventDefault();el.click();return;
    }
    if(key<37 || key>40) return;
    if(/^(INPUT|TEXTAREA)$/.test(el.tagName) && (key===37 || key===39)) return;
    if(el.tagName==='SELECT') return;
    e.preventDefault();e.stopImmediatePropagation();
    var els=controls(), r=el.getBoundingClientRect(), horizontal=key===37 || key===39;
    var direction=key===37 || key===38 ? -1 : 1, best=null, score=Infinity;
    els.forEach(function(item){
      if(item===el || item.contains(el) || el.contains(item)) return;
      var b=item.getBoundingClientRect(),dx=(b.left+b.right-r.left-r.right)/2,dy=(b.top+b.bottom-r.top-r.bottom)/2;
      var along=direction*(horizontal?dx:dy),across=Math.abs(horizontal?dy:dx);
      if(along<1) return;
      var cost=along+across*3;
      if(cost<score){best=item;score=cost;}
    });
    if(best) focus(best); else if(els.indexOf(el)<0) focus(els[0]);
  },true);
})();
