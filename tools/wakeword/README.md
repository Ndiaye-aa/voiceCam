# M2a — Modelo da palavra de ativação (openWakeWord, pt-BR)

O openWakeWord só tem modelos prontos em inglês. Para "Ei câmera" (ou a palavra definitiva — questão
aberta 1 do SDD) é preciso treinar um classificador próprio. O resultado é um único arquivo
`out/wakeword.onnx` (~200 KB), que `tools/fetch-models.sh` copia para os assets do app.

Enquanto o modelo não existe, o app usa o **fallback Vosk** (gramática `["ei câmera", "[unk]"]`):
funciona para desenvolvimento, mas gasta mais bateria e tem mais falsos positivos.

## Escolha da palavra

- 3 ou mais sílabas, sons distintos, rara em conversa durante as gravações.
- Candidatas para testar: "ei câmera", "olá voicecam", "câmera escuta".
- Critério (RNF04): perto de zero falsos positivos em 10 min de fala normal.

## Passo 1 — Positivos sintéticos (Piper, vozes pt-BR)

```bash
python3 -m venv .venv && . .venv/bin/activate
pip install piper-tts==1.2.0
python generate_positives.py --phrase "ei câmera" --out data/positive --n 3000
```

O script varia voz, velocidade e ruído do Piper para cada amostra. Vozes pt-BR usadas: veja
`VOICES` no script (baixadas automaticamente na primeira execução).

## Passo 2 — Positivos reais (obrigatório para validar)

Grave ~50 repetições da palavra com o próprio S25, em ambientes diferentes (silêncio, rua, carro,
com o equipamento na mão), 16 kHz mono WAV, em `data/positive_real/`. Use ~40 no treino e
~10 só na validação.

## Passo 3 — Treino

Use o notebook oficial `notebooks/automatic_model_training.ipynb` do openWakeWord (Colab gratuito
com GPU é suficiente) com o `training_config.yml` deste diretório:

1. No Colab, clone `https://github.com/dscripka/openWakeWord` e instale as dependências do notebook.
2. Pule a etapa de geração com o Piper em inglês: envie `data/positive` e `data/positive_real`
   e aponte o config para elas.
3. Baixe os dados negativos/de fundo indicados no notebook (ACAV100M features, MIT RIR, áudio de fundo).
4. Rode o treino. Saída: `<model_name>.onnx` → renomeie para `out/wakeword.onnx`.

## Passo 4 — Medir (experimento E4)

- Ative o modo de teste no app e veja o score do openWakeWord ao vivo.
- Ajuste o limiar na tela de configurações (padrão 0,5).
- Fale normalmente por 10 min com o app ouvindo: conte os disparos falsos (meta: ~0).
- Repita a palavra 50 vezes: meta ≥ 95% de detecção.
