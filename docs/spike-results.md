# Fase 0 — Resultados do spike

Preencher no Remote Test Lab (S25) ou no próprio S25. Fecha os ADRs 004, 005 e 007 e as questões
abertas 3, 4 e 5 do SDD. **O desenvolvimento das fases M3/M4 só vale depois de E1 e E2 passarem.**

O próprio VoiceCam serve de instrumento: a tela de diagnóstico mostra `isClientSilenced`, o pico de
áudio, o modo `appops` da câmera e salva a árvore de acessibilidade.

| Campo | Valor |
|---|---|
| Aparelho / modelo | |
| Android / One UI | |
| Versão da câmera Samsung (`com.sec.android.app.camera`) | |
| Data | |

## E1 — Microfone da câmera desativado: a câmera grava e o serviço ouve?

1. Shizuku ativo; VoiceCam com escuta ligada e **modo de teste** ligado.
2. Diagnóstico > confirmar `appops RECORD_AUDIO da câmera: allow` (ou o modo original).
3. Via adb: `adb shell appops set com.sec.android.app.camera RECORD_AUDIO ignore`.
4. Abrir a câmera em vídeo e gravar 30 s falando "ei câmera ... pausar gravação".
5. Observar no diagnóstico: `silenciado pelo sistema: false` e `Pico de áudio > 0`; o evento de voz aparece.
6. Conferir o vídeo: gravou? Sem áudio? Algum aviso de erro da câmera?
7. Restaurar: `adb shell appops set com.sec.android.app.camera RECORD_AUDIO allow`.

| Pergunta | Resultado |
|---|---|
| A câmera gravou com `ignore`? | |
| Mostrou erro / recusou? | |
| `isClientSilenced` durante a gravação | |
| Pico de áudio durante a gravação | |
| Comando reconhecido durante a gravação? | |
| **Controle**: sem `ignore`, `isClientSilenced` vira `true`? | |

Se falhar: testar `pm revoke com.sec.android.app.camera android.permission.RECORD_AUDIO` antes de abrir a câmera; depois CameraX (E7) ou ESP32.

## E2 — Botões acionáveis e estado legível na árvore?

1. Acessibilidade do VoiceCam ativa.
2. Diagnóstico > "Salvar árvore da câmera em 5 s" em cada estado: vídeo parado, gravando, pausado, modo foto.
3. Copiar os arquivos de `Downloads/VoiceCam/` para `camera/samsung/src/test/resources/dumps/` com os nomes
   `video_idle.txt`, `recording.txt`, `paused.txt`, `photo_mode.txt`.
4. Ajustar `SamsungSelectors` (ids reais; `VALIDATED_ON`) até `./gradlew :camera:samsung:testDebugUnitTest` passar.
5. Com a escuta ligada (modo de teste desligado), testar os 4 comandos de verdade.

| Botão | id real | clicável por ACTION_CLICK? | precisou de toque por coordenada? |
|---|---|---|---|
| Gravar | | | |
| Pausar | | | |
| Continuar | | | |
| Parar | | | |
| Cronômetro | | — | — |

## E3 — Shizuku offline e restauração após travamento

1. Iniciar o Shizuku, desligar o Wi-Fi, esperar 2 h; o Shizuku continua ativo?
2. Começar uma gravação pelo VoiceCam e matar o app: `adb shell am force-stop dev.ndiaye.voicecam`.
3. Abrir o VoiceCam: o diagnóstico mostra `Restauração pendente: não` e `appops` de volta ao original?

## E4 — Reconhecimento (RNF02, RNF04)

- Latência fim da fala → vibração de aceito: ____ ms (meta < 1000).
- Acerto em 50 comandos: ____ % (meta ≥ 95%).
- Falsos positivos em 10 min de fala normal: ____ (meta ≈ 0).
- Motor da palavra de ativação: openWakeWord / fallback Vosk.

## E5 — Bateria em espera (RNF03)

- Escuta ligada por 1 h com tela desligada: ____ % (proposta < 5%/h).

## E8 — Reinício do aparelho (novo)

1. Reiniciar o S25.
2. Aparece a notificação "VoiceCam parado após reiniciar"?
3. Passos necessários até voltar a ouvir (Shizuku por depuração sem fio + abrir o app + iniciar escuta): ____
