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
        ['Inicio', 'Todo en un solo lugar', 'Pantalla de inicio de CodeHub', 'Todas las áreas de CodeHub, descargas en curso, apps instaladas y tu perfil'],
        ['CodeSu', 'Motor Android con permisos reales', 'Herramientas CodeSu en CodeHub', 'CodeService, apps en segundo plano, turbo de caché, debloater y modo juegos'],
        ['CodeHub Store', 'Apps open source verificadas', 'CodeHub Store con apps open source', 'Apps open source verificadas para Android y Windows, descarga directa sin anuncios'],
        ['Code Assistant móvil', 'Asistente de voz y texto', 'Code Assistant dentro de la app CodeHub', 'Órdenes por voz y texto, acciones locales y rutinas'],
        ['Clima y alertas', 'Pronóstico y alertas en la app', 'Pronóstico y alertas de sismos en CodeHub', 'La ciudad que busques, alertas meteorológicas y sísmicas con heads-up'],
        ['CodeBeat', 'Música, biblioteca y extensiones', 'Reproductor CodeBeat en CodeHub', 'Inicio y biblioteca, descargas offline, listas y extensiones importables'],
        ['CodeStream', 'Videos, música y Shorts', 'CodeStream con videos y Shorts', 'Videos, música y Shorts con pestañas Home, Music, Shorts, Library y Saved'],
        ['Mis aplicaciones', 'Instaladas y actualizaciones', 'Mis aplicaciones instaladas en CodeHub', 'Instaladas, actualizaciones pendientes, historial y "Actualizar todo"'],
        ['Descargas y actualizaciones', 'Descargas y versiones nuevas', 'Descargas y actualizaciones de la app CodeHub', 'Descargas de APK en segundo plano con notificación y aviso de versión nueva'],
        ['Crear mi CV', 'Generador con IA', 'Generador de CV con IA en CodeHub', 'Generador guiado con IA para armar y mejorar tu currículum'],
        ['CodeHub Shield', 'Privacidad móvil', 'CodeHub Shield bloqueando rastreadores', 'Filtro DNS local, rápido o cifrado, con contador de bloqueos y botón de detener'],
        ['Herramientas', 'Utilidades dentro de la app', 'Herramientas de CodeHub dentro de la app', 'Las utilidades de CodeHub reunidas dentro del teléfono'],
        ['Perfil y cuenta', 'ID, recuperación y progreso', 'Perfil y cuenta de CodeHub', 'ID permanente, clave de recuperación y tu progreso con Code Assistant hoy'],
        ['Widgets y atajos', 'Acceso rápido y estado', 'Widgets de clima y acceso rápido de CodeHub', 'Clima, estado del dispositivo (batería, CPU, RAM) y tiles de acceso rápido']
      ],
      en: [
        ['Home', 'Everything in one place', 'CodeHub home screen', 'Every area of CodeHub, active downloads, installed apps and your profile'],
        ['CodeSu', 'Android engine with real permissions', 'CodeSu tools in CodeHub', 'CodeService, background apps, cache turbo, debloater and game mode'],
        ['CodeHub Store', 'Verified open-source apps', 'CodeHub Store with open-source apps', 'Verified open-source apps for Android and Windows, direct download without ads'],
        ['Code Assistant mobile', 'Voice and text assistant', 'Code Assistant inside the CodeHub app', 'Voice and text commands, local actions and routines'],
        ['Weather and alerts', 'Forecasts and alerts in the app', 'Weather and earthquake alerts in CodeHub', 'Any city you search, weather alerts and earthquake alerts with a heads-up'],
        ['CodeBeat', 'Music, library and extensions', 'CodeBeat player in CodeHub', 'Home and library, offline downloads, playlists and importable extensions'],
        ['CodeStream', 'Videos, music and Shorts', 'CodeStream with videos and Shorts', 'Videos, music and Shorts with Home, Music, Shorts, Library and Saved tabs'],
        ['My apps', 'Installed apps and updates', 'Installed apps in CodeHub', 'Installed apps, pending updates, history and "Update all"'],
        ['Downloads and updates', 'Downloads and new versions', 'Downloads and updates in the CodeHub app', 'APK downloads in the background with notification and new version alerts'],
        ['Build my CV', 'AI-guided generator', 'AI CV builder in CodeHub', 'AI-guided generator to write and improve your résumé'],
        ['CodeHub Shield', 'Mobile privacy', 'CodeHub Shield blocking trackers', 'Local DNS filter, fast or encrypted, with a blocked-request counter and stop button'],
        ['Tools', 'Utilities inside the app', 'CodeHub tools inside the app', 'CodeHub utilities gathered inside the phone'],
        ['Profile and account', 'ID, recovery and progress', 'CodeHub profile and account', 'Permanent ID, recovery key and your Code Assistant progress'],
        ['Widgets and shortcuts', 'Quick access and status', 'Weather and quick access widgets of CodeHub', 'Weather, device status (battery, CPU, RAM) and quick access tiles']
      ]
    };
    function setLanguage(lang) {
      var strings = copy[lang] || copy.es;
      slides.forEach(function (slide, i) {
        var row = strings[i];
        if (!row) return;
        slide.setAttribute('data-title', row[0]);
        slide.querySelector('img').alt = row[2];
        slide.querySelector('.product-shot-empty strong').textContent = row[0];
        slide.querySelector('.product-shot-empty>span:not(.product-shot-icon)').textContent = row[3];
        slide.querySelector('figcaption b').textContent = row[0].replace(' móvil', '').replace(' mobile', '');
        slide.querySelector('figcaption small').textContent = row[1];
        dots.children[i].setAttribute('aria-label', (lang === 'en' ? 'Screenshot ' : 'Captura ') + (i + 1) + ': ' + row[0]);
      });
    }

    slides.forEach(function (slide, i) {
      var image = slide.querySelector('img');
      var url = (slide.getAttribute('data-image-url') || '').trim();
      if (url && image) {
        image.decoding = 'async';
        image.addEventListener('load', function () { slide.classList.add('has-image'); });
        image.addEventListener('error', function () { slide.classList.remove('has-image'); });
        if (image.complete && image.naturalWidth > 0) slide.classList.add('has-image');
      }
      var dot = document.createElement('button');
      dot.type = 'button';
      dot.addEventListener('click', function () { show(i); });
      dots.appendChild(dot);
    });

    function loadSlide(i) {
      var image = slides[i].querySelector('img');
      if (image) image.loading = 'eager';
    }
    if ('IntersectionObserver' in window) {
      var observer = new IntersectionObserver(function (entries) {
        if (entries.some(function (entry) { return entry.isIntersecting; })) {
          loadSlide(index);
          observer.disconnect();
        }
      }, { rootMargin: '250px' });
      observer.observe(carousel);
    } else loadSlide(index);

    function show(next) {
      index = (next + slides.length) % slides.length;
      if (index !== 0) loadSlide(index);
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
