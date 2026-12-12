# Taxímetro

App de taxímetro para Android. Mide la distancia con el GPS aunque estés usando InDriver, Waze o WhatsApp o tengas la pantalla apagada, y te da el valor de la carrera cuando lo pidas: en pantalla, en la notificación o en voz alta.

## Descargar

Desde el celular abre: **Releases → Taxímetro (última versión) → Taximetro.apk**

## Cómo se usa

1. **Tarifas**: pon tu banderazo, valor por km, valor por minuto de espera, mínima y recargo nocturno. Los valores que trae son de ejemplo.
2. **Iniciar turno** al salir a trabajar. Desde ahí cuenta los km de todo el día.
3. **Iniciar carrera** al recoger al pasajero. También lo puedes hacer desde la notificación.
4. **Decir valor** te lo dice en voz alta, sin mirar el celular.
5. **Terminar y cobrar** al llegar. Te muestra y te dice el valor final.
6. **Terminar turno** al final del día.

## Cómo calcula (Decreto 20261000001075 de 2026, Popayán)

valor = banderazo $3.025 + $121 por cada 80 m recorridos + $121 por cada 60 s de espera

- Si da menos de $6.900, cobra la mínima ($6.900).
- Suma sola el recargo nocturno ($800, de 7 p. m. a 6 a. m.) o el dominical/festivo ($900). Si coinciden, cobra el mayor; no suma los dos.
- Los recargos que se marcan a mano son: app o puerta a puerta $600, aeropuerto $1.500, zona rural $3.200, parcelación $4.000 (Art. 4 Par. 2) y motel $2.300. Zona rural y parcelación no se suman entre sí.
- Redondea a la centena más cercana. En Tarifas puedes ponerle 1 para cobrar el valor exacto.
- La espera solo cuenta por debajo de 5 km/h, que es la velocidad a la que 80 m tardan 60 s.
- Los festivos de Colombia se calculan solos para cualquier año.

## Compilación

GitHub Actions compila la app cada vez que se cambia el código (archivo .github/workflows/compilar.yml) y publica el APK en Releases.
