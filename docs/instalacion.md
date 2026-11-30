# Instalar Kodyfin en un Google TV

De un Google TV recién estrenado a Kodyfin, en unos veinte minutos y casi todo con el mando. El asistente de Kodyfin hace el resto: idioma, aspecto, Jellyfin, las claves y los ajustes de Kodi.

## Lo que hace falta

- El Google TV conectado a internet, y el mando.
- Un móvil con la **app de Jellyfin** y la sesión abierta: con ella se aprueba la entrada (Quick Connect), sin escribir contraseñas en la tele.
- Si se quieren (todo opcional, y se puede hacer después desde Ajustes):
  - la **clave de TMDb**: en [themoviedb.org](https://www.themoviedb.org), Ajustes › API (la «API Key» o el «API Read Access Token»);
  - la **app de Trakt** creada y su Client ID: [cómo crearla](trakt.md);
  - una **cuenta gratuita de OpenSubtitles** ([opensubtitles.com](https://www.opensubtitles.com)): su usuario, no el correo, y su contraseña.

Lo que haya que escribir se puede mandar desde el móvil: el asistente enseña un código QR que abre una página en el móvil, y lo que se pega allí llega solo a la tele (el móvil tiene que estar en la misma wifi).

## 1. Kodi

1. En el Google TV, abre **Google Play**, busca **Kodi** e instálalo. Ábrelo una vez: sale en inglés y con su aspecto de siempre (Estuary).
2. Deja que Kodi instale cosas de fuera de su tienda: **Settings** (el engranaje) › **System** › **Add-ons** › **Unknown sources** › **Yes**.

## 2. El repositorio de Kodyfin

1. **Settings** › **File manager** › **Add source** › **<None>**, escribe `https://vicparramain.github.io/kodyfin/`, **OK**. Como nombre pon `kodyfin` y **OK**.
2. **Settings** › **Add-ons** › **Install from zip file** › **kodyfin** › el archivo `repository.kodyfin-….zip`. Espera al aviso «Kodyfin repository… installed».

## 3. El asistente

1. **Settings** › **Add-ons** › **Install from repository** › **Kodyfin repository** › **Program add-ons** › **Kodyfin setup** › **Install**.
2. Kodi instala todo lo que Kodyfin necesita (unos minutos: Kodyfin, su aspecto, el español, YouTube para los tráileres, OpenSubtitles). Por el camino pregunta dos cosas:
   - «Would you like to switch to this language?» (Spanish): **Yes**.
   - «¿Quieres cambiar a este aspecto?» (Kodyfin TV), y luego «¿Mantener el cambio?»: **Sí** a las dos.

   Si dices que no, o no llegas a tiempo, no pasa nada: el asistente lo hace después.
3. Al acabar, el **asistente se abre solo**. Si no, vuelve a abrir Kodi: se abre cada vez hasta que se termina.

## 4. Los pasos del asistente

A la izquierda se ve por dónde vas. **OK** avanza, **Atrás** vuelve al paso anterior, y los pasos opcionales tienen **Ahora no**.

1. **Idioma y aspecto.** Ya hecho: español de España con reloj de 24 horas, y el aspecto de Kodyfin.
2. **Jellyfin.** Si te pide la dirección (la de las apps de Jellyfin), escríbela o mándala desde el móvil con el código QR. Luego sale un código de seis cifras: en la app de Jellyfin del móvil, **Ajustes › Quick Connect**, escribe el código y apruébalo. Con esa única aprobación entran Kodyfin y JellyCon, que es quien reproduce. Si Kodi pregunta si instala JellyCon, **Sí**.
3. **TMDb** (opcional). Pega la clave desde el móvil, o escríbela con el mando. El asistente la comprueba con TMDb antes de guardarla.
4. **Trakt** (opcional). La primera vez, el Client ID de tu app de Trakt (mejor desde el móvil). Después, **Conectar**: sale un código que se aprueba en `trakt.tv/activate`. Al final pregunta si se manda a Trakt lo que Jellyfin ya tiene como visto: tú decides.
5. **OpenSubtitles** (opcional). Usuario y contraseña, desde el móvil o con el mando. Se guardan solo en el propio OpenSubtitles, que comprueba la cuenta y lo dice.
6. **Ajustes de Kodi.** Solo, en unos segundos: subtítulos con nuestro estilo, avance de 10 s, sin sonidos en los menús, más memoria para el 4K, la tele que se ajusta a cada vídeo, el sonido directo a la barra, el salvapantallas de Kodyfin y sin avisos de otros complementos.
7. **Mando en el móvil.** Kodi pregunta si permite el control remoto: **Sí**. Sale una contraseña: **apúntala**, porque no se vuelve a mostrar. Instala **Kore** o **Yatse** en el móvil: encuentran la tele solos y piden usuario (`kodi`) y esa contraseña.

**Ir a Inicio**, y listo.

## 5. El Google TV, para el sonido y la imagen

- **Sonido a la barra:** en los ajustes del Google TV, **Pantalla y sonido › Audio › Formato de salida de audio: Automático**. Con otro formato la tele no deja pasar el Dolby a la barra.
- **Imagen:** si la tele lo ofrece, **Pantalla y sonido › Avanzado › Ajustar la frecuencia de fotogramas del contenido**, para que Kodi pueda cambiarla con cada vídeo.

Los nombres exactos pueden cambiar con cada versión de Google TV.

## Después

- **Repetir un paso** (otra cuenta, otra clave, otra contraseña para el móvil): Ajustes › Cuentas › **Asistente de configuración**, y OK en el paso.
- **Actualizaciones:** Kodi actualiza Kodyfin solo desde su repositorio.
- **Si el aspecto de Kodyfin no carga:** Kodi vuelve solo a su aspecto de siempre a los 10 segundos, y el asistente sigue con él.
