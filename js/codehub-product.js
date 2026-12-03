/* Small, dependency-free screenshot carousel for the CodeHub product page. */
(function () {
  'use strict';
  function init() {
    var carousel = document.getElementById('app-carousel');
    if (!carousel) return;
    var track = document.getElementById('app-carousel-track');
    var slides = Array.prototype.slice.call(track.querySelectorAll('.product-slide'));
    var dots = document.getElementById('app-carousel-dots');
    var count = document.getElementById('app-carousel-count');
    var index = 0;
    if (!slides.length) return;
    var copy = {
      es: [
        ['Inicio', 'Acceso a las funciones principales', 'Pantalla de inicio de CodeHub'],
        ['JARVIS móvil', 'Asistente integrado en la app Android', 'JARVIS dentro de la app CodeHub'],
        ['CodeSu', 'Funciones avanzadas para Android', 'Herramientas CodeSu en CodeHub'],
        ['Clima', 'Pronóstico y alertas en la app', 'Pronóstico del clima en CodeHub'],
        ['CodeBeat', 'Música y funciones multimedia', 'Reproductor CodeBeat en CodeHub']
      ],
      en: [
        ['Home', 'Quick access to the main features', 'CodeHub home screen'],
        ['JARVIS mobile', 'Assistant built into the Android app', 'JARVIS inside the CodeHub app'],
        ['CodeSu', 'Advanced Android features', 'CodeSu tools in CodeHub'],
        ['Weather', 'Forecasts and alerts in the app', 'CodeHub weather forecast'],
        ['CodeBeat', 'Music and media features', 'CodeBeat player in CodeHub']
      ]
    };
    function setLanguage(lang) {
      var strings = copy[lang] || copy.es;
      slides.forEach(function (slide, i) {
        var row = strings[i];
        slide.setAttribute('data-title', row[0]);
        slide.querySelector('img').alt = row[2];
        slide.querySelector('.product-shot-empty strong').textContent = row[0];
        slide.querySelector('.product-shot-empty>span:not(.product-shot-icon)').textContent = lang === 'en' ? 'SCREENSHOT SLOT' : 'ESPACIO PARA TU CAPTURA';
        slide.querySelector('.product-shot-empty small').innerHTML = lang === 'en' ? 'Paste the URL into <code>data-image-url</code>' : 'Pega la URL en <code>data-image-url</code>';
        slide.querySelector('figcaption b').textContent = row[0].replace(' móvil', '').replace(' mobile', '');
        slide.querySelector('figcaption small').textContent = row[1];
        dots.children[i].setAttribute('aria-label', (lang === 'en' ? 'Screenshot ' : 'Captura ') + (i + 1) + ': ' + row[0]);
      });
    }

    slides.forEach(function (slide, i) {
      var image = slide.querySelector('img');
      var url = (slide.getAttribute('data-image-url') || '').trim();
      if (url && image) {
        image.src = url;
        image.addEventListener('load', function () { slide.classList.add('has-image'); });
        image.addEventListener('error', function () { slide.classList.remove('has-image'); });
      }
      var dot = document.createElement('button');
      dot.type = 'button';
      dot.addEventListener('click', function () { show(i); });
      dots.appendChild(dot);
    });

    function show(next) {
      index = (next + slides.length) % slides.length;
      track.style.transform = 'translateX(-' + (index * 100) + '%)';
      slides.forEach(function (slide, i) {
        slide.classList.toggle('is-active', i === index);
        slide.setAttribute('aria-hidden', i === index ? 'false' : 'true');
        dots.children[i].setAttribute('aria-current', i === index ? 'true' : 'false');
      });
      count.textContent = String(index + 1).padStart(2, '0') + ' / ' + String(slides.length).padStart(2, '0');
    }
    carousel.querySelector('[data-carousel-prev]').addEventListener('click', function () { show(index - 1); });
    carousel.querySelector('[data-carousel-next]').addEventListener('click', function () { show(index + 1); });
    carousel.addEventListener('keydown', function (event) {
      if (event.key === 'ArrowLeft') show(index - 1);
      if (event.key === 'ArrowRight') show(index + 1);
    });
    var startX = null;
    track.addEventListener('touchstart', function (event) { startX = event.changedTouches[0].clientX; }, { passive: true });
    track.addEventListener('touchend', function (event) {
      if (startX === null) return;
      var delta = event.changedTouches[0].clientX - startX;
      if (Math.abs(delta) > 45) show(index + (delta < 0 ? 1 : -1));
      startX = null;
    }, { passive: true });
    document.addEventListener('ch:langchange', function (event) { setLanguage(event.detail && event.detail.lang); });
    setLanguage(document.documentElement.lang === 'en' ? 'en' : 'es');
    show(0);
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init, { once: true });
  else init();
})();
