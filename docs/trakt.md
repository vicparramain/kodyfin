# Trakt en Kodyfin

Kodyfin apunta en tu cuenta de Trakt lo que ves en casa y lo que valoras. Para eso usa una app de Trakt tuya, que creas una vez. Esa cuenta de Trakt es solo para Kodyfin: la única app conectada.

## 1. Crear la app en Trakt (una vez)

1. Entra en [developer.trakt.tv](https://developer.trakt.tv) con tu cuenta de Trakt. Si te lo pide, conecta antes tu cuenta de GitHub verificada (en My Apps, el panel Developer).
2. Ve a **My Apps › Create app** ([developer.trakt.tv/apps/new](https://developer.trakt.tv/apps/new)) y rellena:
   - **App name:** `kodyfin`.
   - **Description** (opcional): por ejemplo, «El Kodi de casa: apunta en Trakt lo que vemos».
   - **App type:** **Development**. Basta para una cuenta de casa: solo tú, y hasta 16 personas que añadas, podéis entrar. No hace falta pedir Production.
   - **Redirect URIs:** `urn:ietf:wg:oauth:2.0:oob`.
   - **Allowed origins:** vacío.
3. Pulsa crear. Al hacerlo aceptas los requisitos del API de Trakt (marca y uso): Kodyfin ya los cumple (abajo).
4. En la pestaña **Credentials** de la app está su **Client ID**. Trakt no da *Client Secret* a estas apps, y Kodyfin no lo necesita.

## 2. Dar el Client ID a Kodyfin

- **En la tele:** Ajustes › Cuentas › Trakt › **ID de la app**. Sale el teclado de Kodi: escríbelo, o mejor envíalo desde el móvil con Kore o Yatse (el teclado de Kodi acepta texto del móvil).
- **En el ordenador de desarrollo:** ponlo en `.env` como `TRAKT_CLIENT_ID` y ejecuta `python tools/dev.py trakt` (o `--pc trakt`). Nunca va al repositorio.

## 3. Conectar la cuenta

Ajustes › Cuentas › **Conectar Trakt**. Sale un código de 8 caracteres y una dirección (hoy `auth.trakt.tv/activate`). En el móvil, entra en esa dirección, escribe el código y aprueba Kodyfin. El aviso se cierra solo y la fila muestra tu nombre. Kodyfin no pide tu contraseña de Trakt.

Desde entonces, lo que ves en la tele se apunta en Trakt mientras lo ves, y lo que valoras al acabar una película (No me gusta, Me gusta, Me encanta) va a Trakt como 3, 7 y 10.

## 4. Sincronizar lo visto, en los dos sentidos (una vez, con tu permiso)

Ajustes › Cuentas › **Sincronizar lo visto con Trakt** está apagado al principio. Al encenderlo:

- **De Trakt a Kodyfin:** lo que viste en otras apps y Trakt tiene apuntado se marca como visto en Jellyfin, con la fecha de Trakt y en todas sus copias. Solo lo que seguro es lo mismo: las películas por sus ids, los capítulos por los suyos propios, y por temporada y número solo cuando la serie se numera igual en los dos sitios. Lo dudoso (el anime numerado de corrido, por ejemplo) se queda sin marcar: mejor que falte una marca a que sobre una equivocada. Lo que viste fuera y aún no está en Jellyfin (un capítulo visto el día que salió) espera y se marca cuando llegue. Nunca desmarca nada ni borra nada de Trakt.
- **De Kodyfin a Trakt:** lo que Jellyfin tiene como visto y Trakt no, cada cosa con su fecha. Lo que Trakt ya tiene no se repite, aunque lo haya enviado otro aparato, y lo que vino de Trakt no vuelve.

La primera vez se pasan los dos historiales, poco a poco y cuando nadie usa la tele. Después, al encender Kodi, al despertar la tele y cada tres horas, solo lo nuevo; así entra también lo que veáis en el móvil.

Antes de encenderlo puedes ver qué haría, sin tocar nada: en el ordenador, `python tools/trakt_login.py` (conecta el ordenador) y `python tools/trakt_login.py --plan`. El 29 de noviembre de 2026 decía: marcar en Jellyfin 32 películas y 176 capítulos vistos en otras apps, y mandar a Trakt 111 películas y 60 capítulos.

## 5. Desconectar

Ajustes › Cuentas › **Desconectar**. Kodyfin deja de usar la cuenta, la quita de las apps conectadas de Trakt y borra lo que guardaba de ella. Lo que ya está en Trakt se queda allí.

## Lo que pide Trakt, y cómo se cumple

- **El aviso:** «Kodyfin usa Trakt, pero Trakt no la respalda ni la certifica», en Acerca de.
- **Su marca:** el logo es opcional y Kodyfin no lo usa: nombra Trakt con palabras y mantiene su propio aspecto.
- **Uso justo:** una petición cada vez, una escritura por segundo como mucho, y respeta las esperas que pide Trakt. Solo pregunta lo que cambió (sus *last activities*) y guarda lo que lee.
- **Privacidad:** abajo.
- **Para ti, como dueño de la app:** sigue las novedades del API en [github.com/trakt/trakt-api](https://github.com/trakt/trakt-api) (Watch, al menos sus Discussions), como pide Trakt al crear una app. Y úsala: Trakt borra las apps que pasan 30 días seguidos sin uso, y las que en sus primeros 30 días solo se usaron para pruebas. Con Kodyfin conectada en la tele, el uso es diario.

## Privacidad

Kodyfin guarda en la tele, en la carpeta de datos del servicio (`service.kodyfin/trakt`), y en ningún otro sitio:

- el acceso a tu cuenta (el *token*, que caduca a los 7 días y se renueva solo) y tu nombre de Trakt, para Ajustes;
- qué le envió a Trakt o trajo de Trakt y cuándo, para no repetirlo ni devolverlo, lo que Trakt tenía visto la última vez que lo miró, para saber qué es nuevo, y lo visto que aún espera a llegar a Jellyfin (solo ids y fechas);
- tus valoraciones de Trakt y lo que Trakt tiene como visto, que lee una vez al día para las recomendaciones de Inicio;
- las valoraciones que esperan a que haya conexión.

Desconectar lo borra todo y retira a Kodyfin de tu cuenta. También puedes retirarla desde Trakt, en sus apps conectadas. De Trakt solo llega a Jellyfin lo visto (con su fecha), y solo con la sincronización encendida.
