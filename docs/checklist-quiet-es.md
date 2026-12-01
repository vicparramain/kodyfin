# El launcher de Google TV en silencio: lo que se hace a mano

Esto es lo que solo se puede cambiar con el mando, en la propia tele. Lo demás lo hace
`python tools/tvnight.py quiet` por adb. Los detalles y las fuentes están en [quiet-launcher.md](quiet-launcher.md).

Antes de empezar: Kodyfin delante y nada reproduciéndose.

## 1. Modo Solo aplicaciones

Hay que activarlo en cada perfil de Google TV, si hay más de uno.

1. En Kodyfin, abre Ajustes > Ajustes de Android.
2. Entra en Cuentas y perfiles. En algunos menús se llama Cuentas e inicio de sesión.
3. Elige tu perfil.
4. Modo Solo aplicaciones > Activar.

Qué cambia:
- La pantalla de Google TV solo enseña tus apps, más algún anuncio o avance de estrenos.
- No hay recomendaciones personalizadas.
- Google avisa de que en este modo no funcionan la Búsqueda ni el Asistente de Google: el botón del micrófono
  del mando deja de buscar. Si lo usáis, quizá no os compense este paso.
- Tampoco funciona la lista de pendientes de Google TV.

Pruébalo enseguida:
- [ ] Buscar en Kodyfin, con el micrófono: di un título. Usa otro servicio (el reconocimiento de voz de
  Google), así que debería seguir funcionando. Si no te entiende o da error, desactiva el modo.

Para deshacerlo: la misma página, Modo Solo aplicaciones > Desactivar.

## 2. Tráileres automáticos

- [ ] En la página de tu perfil, desactiva la reproducción automática de tráileres, si aparece.

## 3. Privacidad

- [ ] Ajustes > Privacidad > Anuncios: elimina el ID de publicidad, o desactiva la personalización de anuncios.
- [ ] Ajustes > Privacidad > Uso y diagnóstico: desactivado.

## 4. El salvapantallas de Google

Este paso no se toca a mano: lo apaga `quiet apply --with screensaver`. Lo que verás después:

- El salvapantallas de Kodyfin sigue igual.
- Ya no sale el Modo Ambiente de Google. En su lugar, el Google TV se duerme y la Frame pasa a Modo Arte:
  - tras 15 minutos sin tocar nada en otra app;
  - o 15 minutos después de que el salvapantallas de Kodyfin se aparte, que lo hace a la hora.
- Si entras en Ajustes > Sistema > Modo Ambiente, puede volver a activarse. `python tools/tvnight.py quiet check`
  dice cómo está.
- Para recuperar el Modo Ambiente: `python tools/tvnight.py quiet restore --yes --with screensaver`.

## 5. Después de los cambios, con el mando

- [ ] Inicio te lleva a Kodyfin.
- [ ] Mantener Inicio abre el panel de ajustes rápidos.
- [ ] Los botones de YouTube, Netflix y ☆ abren lo suyo.
- [ ] La Play Store y Ajustes de Android se abren desde Kodyfin.
- [ ] En un vídeo, mantener ◀ o ▶ avanza rápido, y el volumen sube y baja.
- [ ] Buscar con el micrófono funciona.

Si algo falla, todo lo de adb se deshace con `python tools/tvnight.py quiet restore --yes`. El modo Solo
aplicaciones se deshace a mano, en la página del paso 1.
