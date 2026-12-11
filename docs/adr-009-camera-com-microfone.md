# ADR-009 — A câmera grava com o próprio microfone (sem Shizuku)

- **Status:** aceito
- **Substitui:** a seção 7 do SDD ("Controle do microfone da câmera") e o módulo `:system:shizuku`
- **Data do teste que motivou:** 2026-11-24

## Contexto

O SDD (seção 7) partia desta premissa: *enquanto a câmera grava vídeo com áudio, o Android entrega silêncio
aos outros apps*. Sem tratamento, o VoiceCam ficaria surdo justamente quando precisa ouvir "pausar" e "parar".

A solução adotada era desativar o microfone da câmera (`appops set com.sec.android.app.camera RECORD_AUDIO ignore`)
via Shizuku antes de gravar e restaurá-lo depois. O vídeo saía mudo no MVP, e havia toda uma maquinaria de
"restauração pendente" para que o microfone nunca ficasse desativado por acidente (RNF05).

O experimento E1 foi feito para confirmar essa premissa antes de seguir adiante.

## Evidência (E1, 2026-11-24)

Aparelho: **Galaxy S25 FE (SM-S731B)**, **Android 17 / One UI 9** (`CP2A.260605.016.S731BXXUACZJC`),
câmera Samsung **17.0.00.76**. Acesso remoto por adb sobre Tailscale.

1. **O Android não silenciou o VoiceCam.** Em duas gravações manuais, com o microfone da câmera **ativo**:
   - 22:45:17 → 22:45:32: comandos `STOP` e `START` reconhecidos durante a gravação;
   - 22:46:03 → 22:46:38: comandos `START` e 3× `PAUSE` reconhecidos durante a gravação;
   - `isClientSilenced` ficou `false` o tempo todo.
2. **O vídeo saiu com áudio normal.** `20261124_224516.mp4`: trilha AAC de 14,5 s, média −22,8 dB, pico −0,1 dB.
3. **O mecanismo antigo nem funcionava nesse aparelho.** `appops set <pacote> RECORD_AUDIO ignore` retorna
   `exit=0` mas não muda nada no Android 17. Só a variante `appops set --uid … ignore` tem efeito
   (o modo por UID original é `foreground`).

## Decisão

A câmera grava com o próprio microfone e o VoiceCam ouve em paralelo. Foram removidos:

- o desativar/restaurar do microfone (`CameraMicGate`, `AppOpsCameraMicGate`, a marca de restauração pendente);
- o módulo `:system:shizuku` e a dependência do Shizuku/depuração sem fio;
- os estados de microfone da máquina de estados (`MicStatus`, `MUTING`/`RESTORING`) e o temporizador `SAVE_SETTLE`.

Consequências:

- **o vídeo tem áudio já no MVP** (a fase 2 do SDD deixa de ser necessária para isso);
- os comandos falados ("ei câmera… parar gravação") ficam audíveis no vídeo — aceito;
- a configuração no celular fica bem mais simples: sem Shizuku, sem depuração sem fio, nada a refazer após reiniciar
  além de abrir o app e tocar em "Iniciar escuta";
- a máquina de estados fica menor; o invariante RNF05 ("microfone nunca fica desativado") vira
  "nenhuma sequência de eventos deixa a máquina presa", testado por exploração exaustiva.

## Riscos e mitigação

| Risco | Mitigação |
|---|---|
| Outra versão do Android/One UI voltar a silenciar o app durante a gravação | O serviço vigia `isClientSilenced`; se ficar `true`, vibra erro e mostra a notificação persistente `VOICE_SILENCED` ("VoiceCam não está ouvindo") até voltar ao normal |
| O comando de voz nativo da câmera passa a ouvir tudo (antes ficava surdo) e pode reagir junto | Item **obrigatório** no checklist do app: desligar em Câmera > Configurações > Métodos de disparo. Só dá para desligar fora de ligações. Validar no E2 |
| A evidência vem de duas gravações curtas | Repetir com 3 gravações de ~1 min (roteiro em `spike-results.md`) |

## Se for preciso voltar atrás

O código antigo está no commit `f99e37f` (branch `main`). Para funcionar no Android 17, o gate precisaria usar
`appops set --uid` e restaurar para `foreground` em vez de `allow`.
