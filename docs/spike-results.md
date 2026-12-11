# Fase 0 — Resultados do spike

Feito no próprio aparelho, com acesso remoto por adb sobre Tailscale. O E1 levou à decisão do
[ADR-009](adr-009-camera-com-microfone.md): a câmera grava com o próprio microfone e o Shizuku saiu do projeto.

O próprio VoiceCam serve de instrumento: a tela de diagnóstico mostra `isClientSilenced` e o pico de áudio,
salva a árvore de acessibilidade, e o log (`files/logs/voicecam.log`, lido com
`adb shell run-as dev.ndiaye.voicecam cat …`) registra palavra de ativação, comandos e transições.

| Campo | Valor |
|---|---|
| Aparelho / modelo | Galaxy S25 FE (SM-S731B) |
| Android / One UI | Android 17 / One UI 9 (`CP2A.260605.016.S731BXXUACZJC`) |
| Versão da câmera Samsung (`com.sec.android.app.camera`) | 17.0.00.76 |
| Data | 2026-11-24 |

## E1 — Com a câmera gravando, o serviço ouve? ✅ (premissa do SDD derrubada)

Pergunta original: com o microfone da câmera desativado, a câmera grava e o serviço ouve? Na prática o teste
respondeu a uma pergunta melhor: **com o microfone da câmera ATIVO, o serviço continua ouvindo.**

| Pergunta | Resultado |
|---|---|
| `isClientSilenced` durante a gravação (microfone da câmera ativo) | `false` o tempo todo |
| Comando reconhecido durante a gravação? | Sim: `STOP`, `START`, 3× `PAUSE` em duas gravações (15 s e 35 s) |
| O vídeo tem áudio? | Sim: AAC, média −22,8 dB, pico −0,1 dB (`20261124_224516.mp4`) |
| `appops set <pacote> RECORD_AUDIO ignore` funciona? | **Não**: retorna `exit=0` sem mudar nada. Só `--uid` funciona |
| Controle: o app segue funcionando sem o Shizuku? | Sim (o desativar falhou e o app abortou com segurança, sem abrir a câmera) |

### Confirmação ✅ (2026-12-11, versão sem Shizuku, por USB)

3 gravações abertas e paradas **na mão**, com o **modo de teste ligado**, dizendo "ei câmera, pausar gravação"
várias vezes em cada uma. Microfone da câmera ativo o tempo todo.

| Gravação | Duração | "ei câmera" ouvido | "pausar" entendido | `isClientSilenced` | Áudio do vídeo |
|---|---|---|---|---|---|
| 1 (`20261211_153726.mp4`) | 40 s | 6 | 5 (1 janela expirou) | `false` | AAC, média −16 dB |
| 2 (`20261211_153911.mp4`) | 51 s | 7 | 7 | `false` | AAC, média −17 dB |
| 3 (`20261211_154008.mp4`) | 15 s | 3 | 3 | `false` | AAC, média −18 dB |
| **Total** | | **16** | **15 de 16 (94%)** | nunca silenciado | todos com áudio |

Nenhum comando errado (nenhum `START`/`STOP` falso). Tempo de "palavra de ativação" até "comando" no log:
0,7 s a 2,2 s. **E1 encerrado: a premissa do ADR-009 se confirmou.**

## E2 — Botões acionáveis e estado legível na árvore?

1. Acessibilidade do VoiceCam ativa.
2. Diagnóstico > "Salvar árvore da câmera em 5 s" em cada estado: vídeo parado, gravando, pausado, modo foto.
3. Copiar os arquivos de `Downloads/VoiceCam/` para `camera/samsung/src/test/resources/dumps/` com os nomes
   `video_idle.txt`, `recording.txt`, `paused.txt`, `photo_mode.txt`.
4. Ajustar `SamsungSelectors` (ids reais; `VALIDATED_ON`) até `./gradlew :camera:samsung:testDebugUnitTest` passar.
5. Com a escuta ligada (modo de teste desligado), testar os 4 comandos de verdade.

Dumps reais em 2026-12-11 (agora em `camera/samsung/src/test/resources/dumps/`). Os cliques ainda não foram
testados: as duas últimas colunas se preenchem no E2 de ponta a ponta.

| Botão | id real | Descrição | clicável por ACTION_CLICK? | precisou de toque por coordenada? |
|---|---|---|---|---|
| Gravar | `center_button_container` (**o mesmo do "Tirar foto"**) | "Iniciar gravação" | sim | não |
| Pausar | `pause_button` | "Pausar" | sim | não |
| Continuar | `pause_button` (**o mesmo do pausar**) | "Retomar" | sim | não |
| Parar | `stop_button` | "Parar gravação" | sim | não |
| Cronômetro | `recording_time` | texto "00:00:01" | — | — |

**E2 de ponta a ponta ✅ (2026-12-11, 15:51–15:54):** com a câmera fechada, "iniciar gravação" abriu a câmera
no modo vídeo e clicou em gravar (2 de 2). Um ciclo completo por voz — iniciar → pausar → continuar → parar →
Espera — com os 4 cliques por `ACTION_CLICK`, sem toque por coordenada. Reação da tela ao clique: 0,1 s a 0,5 s.
Ainda vale repetir mais ciclos por voz (só 1 completo no log) e o caso "câmera no modo foto antes de iniciar".

**Defeito encontrado e corrigido:** o id candidato `center_button` existe também no modo foto, que era
classificado como "vídeo parado". "Iniciar gravação" com a câmera no modo foto teria tirado uma foto. Agora o
botão de gravar é reconhecido só pela descrição "Iniciar gravação", e o modo foto é classificado como `UNKNOWN`.

Observação de 2026-11-24: nas gravações manuais, o observador acompanhou certo
`CLOSED → VIDEO_IDLE → RECORDING → VIDEO_IDLE → CLOSED` com os seletores candidatos. Ainda faltam a pausa e os cliques.

**Pré-requisito:** comando de voz da própria câmera **desligado** (Câmera > Configurações > Métodos de disparo).
Agora que a câmera grava com o microfone, ela ouve os mesmos comandos. Só dá para desligar fora de ligações.

## E3 — Shizuku offline e restauração após travamento

**Não se aplica** desde o ADR-009 (não há Shizuku nem microfone a restaurar).

Lição que vale guardar: `adb shell am force-stop dev.ndiaye.voicecam` **desliga a acessibilidade** do app.
Depois de qualquer teste que use `force-stop`, religar com
`adb shell settings put secure enabled_accessibility_services dev.ndiaye.voicecam/dev.ndiaye.voicecam.service.CameraAccessibilityService`.

## E4 — Reconhecimento (RNF02, RNF04)

- Latência fim da fala → vibração de aceito: ____ ms (meta < 1000).
- Acerto em 50 comandos: ____ % (meta ≥ 95%).
- Falsos positivos em 10 min de fala normal: ____ (meta ≈ 0).
- Motor da palavra de ativação: openWakeWord / fallback Vosk.

Medir pelo log: cada "palavra de ativação" e cada "comando X" do `VoiceService` tem horário. Anotar à parte o
que foi dito de verdade para comparar.

## E5 — Bateria em espera (RNF03)

- Escuta ligada por 1 h com tela desligada: ____ % (proposta < 5%/h).

## E8 — Reinício do aparelho (novo)

1. Reiniciar o S25.
2. Aparece a notificação "VoiceCam parado após reiniciar"?
3. Passos necessários até voltar a ouvir (esperado: abrir o app + iniciar escuta): ____
