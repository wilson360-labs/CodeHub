/* product-motion.js — movimiento de la portada CodeHub.
   Progressive enhancement: sin JS (o con animaciones apagadas) el
   contenido queda visible. Usa IntersectionObserver + Web Animations
   API-free transforms y respeta prefers-reduced-motion y data-anim="0". */
(function () {
  'use strict';

  var root = document.documentElement;
  var reducedQuery = window.matchMedia ? window.matchMedia('(prefers-reduced-motion: reduce)') : null;

  function motionOff() {
    return (reducedQuery && reducedQuery.matches) || root.getAttribute('data-anim') === '0';
  }

  function init() {
    if (!document.body || !document.body.classList.contains('codehub-product-home')) return;

    var art = document.querySelector('.product-hero-art');
    var device = art && art.querySelector('.product-device');
    var revealables = [];
    var observer = null;

    function markReveal(nodes, step) {
      Array.prototype.forEach.call(nodes, function (node, i) {
        if (!node || node.classList.contains('pm-reveal')) return;
        node.classList.add('pm-reveal');
        if (step) node.style.setProperty('--pm-delay', (Math.min(i, 6) * step) + 'ms');
        revealables.push(node);
      });
    }

    function revealAll() {
      revealables.forEach(function (node) { node.classList.add('pm-in'); });
    }

    function setupReveal() {
      markReveal(document.querySelectorAll('.product-section-heading'), 0);
      markReveal(document.querySelectorAll('.product-feature'), 55);
      markReveal(document.querySelectorAll('.product-origin-grid > *'), 90);
      markReveal(document.querySelectorAll('.product-tools-card'), 0);
      markReveal(document.querySelectorAll('.product-contact-grid > *'), 90);

      if (!('IntersectionObserver' in window)) { revealAll(); return; }

      observer = new IntersectionObserver(function (entries) {
        entries.forEach(function (entry) {
          if (!entry.isIntersecting) return;
          entry.target.classList.add('pm-in');
          observer.unobserve(entry.target);
        });
      }, { rootMargin: '0px 0px -8% 0px', threshold: 0.14 });

      revealables.forEach(function (node) { observer.observe(node); });

      /* Red de seguridad: si el usuario salta la sección (ancla, scroll
         rápido o arrastre), el observer puede no registrar la entrada de
         una fila y esa fila quedaría invisible. Al hacer scroll revelamos
         todo lo que ya está dentro o por encima de la ventana. */
      var ticking = false;
      function revealVisible() {
        var limit = (window.innerHeight || 800) * 0.92;
        revealables.forEach(function (node) {
          if (node.classList.contains('pm-in')) return;
          if (node.getBoundingClientRect().top < limit) node.classList.add('pm-in');
        });
      }
      function onScroll() {
        if (ticking) return;
        ticking = true;
        window.requestAnimationFrame(function () {
          ticking = false;
          revealVisible();
        });
      }
      window.addEventListener('scroll', onScroll, { passive: true });
      window.addEventListener('resize', onScroll, { passive: true });
      onScroll();
    }

    function enable() {
      if (motionOff()) { root.classList.remove('pm-motion'); revealAll(); return; }
      root.classList.add('pm-motion');
    }

    enable();
    setupReveal();

    /* Inclinación 3D + brillo que sigue al puntero (solo ratón/trackpad). */
    if (art && device && window.matchMedia && window.matchMedia('(hover: hover) and (pointer: fine)').matches) {
      var frame = 0;
      var ry = 0;
      var rx = 0;
      var gx = 50;
      var gy = 40;

      function apply() {
        frame = 0;
        art.style.setProperty('--pm-ry', ry.toFixed(2) + 'deg');
        art.style.setProperty('--pm-rx', rx.toFixed(2) + 'deg');
        art.style.setProperty('--pm-x', gx.toFixed(1) + '%');
        art.style.setProperty('--pm-y', gy.toFixed(1) + '%');
      }

      function queue() { if (!frame) frame = requestAnimationFrame(apply); }

      art.addEventListener('pointerenter', function () {
        if (motionOff()) return;
        art.classList.add('is-tilting');
      });
      art.addEventListener('pointermove', function (event) {
        if (motionOff()) return;
        var rect = art.getBoundingClientRect();
        var px = (event.clientX - rect.left) / rect.width - 0.5;
        var py = (event.clientY - rect.top) / rect.height - 0.5;
        ry = px * 8;
        rx = py * -6;
        gx = 50 + px * 46;
        gy = 42 + py * 40;
        queue();
      });
      art.addEventListener('pointerleave', function () {
        art.classList.remove('is-tilting');
        ry = rx = 0;
        gx = 50;
        gy = 40;
        queue();
      });
    }

    /* El interruptor de animaciones del panel puede cambiar en caliente. */
    if ('MutationObserver' in window) {
      new MutationObserver(function () {
        if (motionOff()) {
          root.classList.remove('pm-motion');
          revealAll();
        } else {
          root.classList.add('pm-motion');
        }
      }).observe(root, { attributes: true, attributeFilter: ['data-anim'] });
    }

    if (reducedQuery) {
      var onChange = function () { if (reducedQuery.matches) { root.classList.remove('pm-motion'); revealAll(); } };
      if (reducedQuery.addEventListener) reducedQuery.addEventListener('change', onChange);
      else if (reducedQuery.addListener) reducedQuery.addListener(onChange);
    }
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init, { once: true });
  else init();
})();
