# Instalar Kodyfin en un Google TV

De un Google TV recién estrenado a Kodyfin, en unos veinte minutos y casi todo con el mando. Kodi pone lo básico, y el asistente de Kodyfin hace el resto: el idioma, el aspecto, la entrada en Jellyfin, las claves y los ajustes de Kodi.

Sirve para Kodi 21 (Omega) y Kodi 22 (Piers): los pasos son los mismos.

## Lo que hace falta

- El Google TV conectado a internet, y su mando.
- Un móvil con la **app de Jellyfin** y la sesión abierta: con ella se aprueba la entrada (Quick Connect), sin escribir contraseñas en la tele.
- El móvil en **la misma wifi que la tele**, si quieres mandar desde él lo que haya que escribir.
- Si se quieren (todo es opcional y se puede hacer después desde Ajustes):
  - la **clave de TMDb**: en [themoviedb.org](https://www.themoviedb.org), en tu cuenta, Ajustes › API (la «API Key» o el «API Read Access Token»);
  - la **app de Trakt** creada y su Client ID: [cómo crearla](trakt.md);
  - una **cuenta gratuita de OpenSubtitles** ([opensubtitles.com](https://www.opensubtitles.com)): su usuario, no el correo, y su contraseña.

Lo que haya que escribir se puede mandar desde el móvil: el asistente enseña un código QR que abre una página en el móvil, y lo que se escribe o se pega allí llega solo a la tele.

## 1. Kodi

Hasta que se instala el español, Kodi sale en inglés y con su aspecto de siempre (Estuary). Los nombres en negrita son los que se ven en la tele. En sus preguntas de sí o no, Kodi suele dejar marcado **No**: pulsa a la izquierda para ir a **Yes** antes de OK.

1. En el Google TV, abre **Google Play**, busca **Kodi** e instálalo. Ábrelo una vez.
2. Deja que Kodi instale complementos de fuera de su tienda: **Settings** (la rueda dentada, arriba a la izquierda) › **System** › **Add-ons** › **Unknown sources**. Kodi avisa de que los complementos tendrán acceso a los datos del aparato: **Yes**.

## 2. El repositorio de Kodyfin

1. **Settings** › **File manager** › **Add source** › **<None>**. Escribe `https://vicparramain.github.io/kodyfin/` y pulsa **OK**. Abajo, como nombre, pon `kodyfin` y pulsa **OK**.
2. **Settings** › **Add-ons** › **Install from zip file** › **kodyfin** › el archivo `repository.kodyfin-….zip`. Al momento sale el aviso «Kodyfin repository Add-on installed».

## 3. El asistente

1. **Settings** › **Add-ons** › **Install from repository** › **Kodyfin repository** › **Program add-ons** › **Kodyfin setup** › **Install**. Kodi enseña la lista de lo que va a instalar con él («The following additional add-ons will be installed»): **OK**.
2. Kodi instala todo lo que Kodyfin necesita, unos minutos: el español, el aspecto de Kodyfin, Kodyfin, YouTube para los tráileres y OpenSubtitles para los subtítulos. Por el camino pregunta tres cosas. En las dos primeras Kodi deja marcado **No**: pulsa a la izquierda antes de OK.
   - «Spanish. Would you like to switch to this language?»: **Yes**. Kodi pasa al español.
   - «Kodyfin TV. ¿Te gustaría cambiar a este skin?»: **Sí**. Kodi cambia al aspecto de Kodyfin…
   - …y enseguida, ya con el aspecto nuevo, «¿Desea mantener el skin? ¿Quieres mantener el cambio?», con **Sí** ya marcado: OK antes de 10 segundos.

   Si dices que no, o la cuenta atrás se acaba, no pasa nada: el asistente lo vuelve a intentar y te avisa antes.
3. Unos segundos después, el **asistente se abre solo**. Si no se abre, sal de Kodi y vuelve a entrar: se abre cada vez que entras hasta que lo terminas.

## 4. Los pasos del asistente

A la izquierda se ve por dónde vas: el paso de ahora resaltado, los hechos con una marca verde, los que dejas para luego con un guion. **OK** sigue, **Atrás** vuelve al paso anterior, y los pasos opcionales tienen **Ahora no**.

1. **Bienvenido a Kodyfin.** Dice lo que conviene tener a mano. **Empezar**. Con **Atrás** sales, y el asistente vuelve la próxima vez que abras Kodi.
2. **Idioma y aspecto.** Ya hecho: español de España con el reloj de 24 horas, y el aspecto de Kodyfin.
3. **Jellyfin** (obligatorio).
   - Si te pide **la dirección de Jellyfin** (la misma que usas en la app del móvil), escríbela con **Escribirla con el mando** o mándala desde el móvil con el código QR. El asistente comprueba que en esa dirección hay un Jellyfin.
   - Luego sale un **código de seis cifras** muy grande, con lo que le queda (diez minutos). En el móvil, abre la app de Jellyfin, ve a **Ajustes › Quick Connect**, escribe el código y apruébalo. Si tardas y caduca, sale otro solo.
   - Con esa única aprobación entran Kodyfin y JellyCon, que es quien reproduce los vídeos. Si JellyCon no estaba, Kodi pregunta «¿Te gustaría descargar este complemento?»: el asistente dice que sí él solo (si la pregunta se queda en pantalla, **Sí**). Instala la versión de JellyCon con la que Kodyfin va fluido; si el aparato tenía el repositorio de Jellyfin, antes lo desactiva, para que Kodi no la cambie, y lo dice en una línea («Repositorio de Jellyfin · Desactivado»). Si JellyCon ya estaba y venía de ese repositorio, también lo desactiva, para que Kodi deje de actualizarlo desde allí.
   - Sale «Hola», con tu nombre.
4. **TMDb** (opcional). Pega la clave desde el móvil, o escríbela con el mando. El asistente la comprueba con TMDb antes de guardarla. Con ella llegan el Top 10, Recomendado para ti y las fichas de los actores.
5. **Trakt** (opcional). La primera vez, el Client ID de tu app de Trakt (mejor desde el móvil: es largo); el asistente comprueba que Trakt lo conoce. Después, **Conectar**: sale un código que se aprueba en `trakt.tv/activate` desde el móvil. Al final pregunta si sincronizar lo visto en los dos sentidos: **Sí, sincronizar** o **Ahora no** (se cambia luego en Ajustes; [qué hace](trakt.md)).
6. **OpenSubtitles** (opcional). Usuario (no el correo) y contraseña, desde el móvil o con el mando. Se guardan solo en el propio complemento de OpenSubtitles, que comprueba la cuenta; el asistente dice si la aceptó.
7. **Ajustes de Kodi.** Solo, en unos segundos, línea a línea: subtítulos con nuestro estilo, avance de 10 s, sin sonidos en los menús, listas sin «..», más memoria para el 4K, la tele que se ajusta a cada vídeo, el sonido directo a la barra, el salvapantallas de Kodyfin y sin avisos de otros complementos. **Seguir**.
8. **Mando en el móvil.** Kodi muestra un aviso, «¡Advertencia! Cualquiera que tenga acceso a la interfaz web podrá controlar completamente esta aplicación…» y «¿Continuar?»: **Sí**. Es lo que deja manejar la tele desde el móvil, y la contraseña que pone el asistente la protege.
9. **Todo listo.** Sale la contraseña para el móvil, en cuatro grupos de cuatro letras: **apúntala**, porque no se vuelve a mostrar. Instala **Kore** o **Yatse** en el móvil: encuentran la tele solos y, si piden datos, el usuario es `kodi` y la contraseña, esa. **Ir a Inicio**, y a ver algo.

## 5. El Google TV, para el sonido y la imagen

Una vez, en los ajustes del propio Google TV (fuera de Kodi):

- **Sonido a la barra:** **Todos los ajustes › Pantalla y sonido › Opciones de audio › Formato de salida: Automático (recomendado)**. Con otro formato el Dolby no llega a la barra como debe; si cambias algo aquí, Google aconseja desenchufar el Google TV un minuto.
- **Imagen:** **Todos los ajustes › Pantalla y sonido › Adaptarse a la velocidad de fotogramas del contenido**, activado (o **Siempre**), para que Kodi pueda cambiarla con cada vídeo.

Los nombres exactos pueden cambiar con cada versión de Google TV.

## Después

- **Repetir un paso** (otra cuenta, otra clave, otra contraseña para el móvil): Ajustes › Cuentas › **Asistente de configuración**, elige el paso y **OK**. Solo se repite ese.
- **Si dejaste el asistente a medias:** vuelve solo cada vez que abras Kodi, con «Seguimos donde lo dejaste», y sigue por el primer paso que falte.
- **Actualizaciones:** Kodi actualiza Kodyfin solo, desde su repositorio. JellyCon se queda en su versión: solo cambia cuando el repositorio de Kodyfin ofrece otra.

## Si algo falla

Casi todo se arregla con **Probar otra vez** o repitiendo el paso más tarde desde Ajustes › Cuentas › Asistente de configuración.

| Lo que dice o pasa | Qué hacer |
| --- | --- |
| El asistente no se abre solo | Sal de Kodi y vuelve a entrar. O ábrelo a mano: con el aspecto de Kodi, **Add-ons › Add-ons de programas › Kodyfin setup** (en inglés, Program add-ons); con el de Kodyfin, Ajustes › Cuentas › Asistente de configuración. |
| «El aspecto de Kodyfin no se quedó puesto» | Kodi vuelve solo a su aspecto si nadie contesta **Sí** a «¿Quieres mantener el cambio?» en 10 segundos. **Probar otra vez** y contesta **Sí**. Con **Seguir así** el asistente sigue con el aspecto de Kodi y lo vuelve a intentar la próxima vez. |
| «La tele no tiene conexión» | Revisa la wifi o el cable de red del Google TV y **Probar otra vez**. |
| «No se encuentra esa dirección» o «En esa dirección no responde ningún Jellyfin» | Copia la dirección tal cual la tiene la app de Jellyfin del móvil (por ejemplo, `jellyfin.ejemplo.org`, sin espacios). Mejor mandarla desde el móvil. |
| «Quick Connect está desactivado» | Ese Jellyfin no deja entrar con código. Pide a quien lo administra que active Quick Connect y **Probar otra vez**. |
| «Jellyfin no responde» | Comprueba la conexión de la tele y que Jellyfin funciona en el móvil; **Probar otra vez**, o **Cambiar la dirección**. |
| El código caducó | No hace falta hacer nada: sale otro solo. Escribe el nuevo. |
| «JellyCon no se instaló» o «no se pudo instalar» | Sin JellyCon no se reproduce nada. **Probar otra vez** y, si Kodi pregunta si lo instala, **Sí**. Si sigue igual, más tarde: Ajustes › Cuentas › Asistente de configuración › Jellyfin › **Preparar JellyCon**. |
| «TMDb no acepta esa clave» | Cópiala entera: la «API Key» (32 letras y números) o el «API Read Access Token» (muy largo). Mejor desde el móvil. |
| «Trakt no reconoce ese Client ID» | Cópialo otra vez de developer.trakt.tv › tu app › Client ID, entero. |
| «OpenSubtitles no acepta ese usuario y contraseña» o «Es el usuario, no el correo» | El usuario de opensubtitles.com, no el correo; y su contraseña. |
| El móvil no abre la página del código QR | El móvil tiene que estar en la misma wifi que la tele, no con datos móviles. Si aun así no abre, usa **Escribirla con el mando**. |
| «Kodi no activó el control remoto» | A su aviso («¡Advertencia!… ¿Continuar?») hay que decir **Sí**: **Probar otra vez** y **Sí**. O **Seguir** y hazlo más tarde desde Ajustes › Cuentas › Asistente de configuración › Mando en el móvil. |
| Perdiste la contraseña del móvil | Ajustes › Cuentas › Asistente de configuración › Mando en el móvil › **Crear otra**. |
| La barra de sonido no recibe Dolby | En el Google TV, Formato de salida en **Automático** (apartado 5). |
