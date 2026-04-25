# CobbleBode Safari Dungeon Entry

Addon Fabric 1.21.1 para controlar entrada na Mina Safari usando `cobblesafari:ticket_dungeon`.

## O que faz

### Modo portal
Intercepta portais de dungeon do CobbleSafari:

- se o player não tiver `cobblesafari:ticket_dungeon`, bloqueia a entrada;
- se tiver, consome 1 ticket;
- seta o timer para 30 minutos;
- marca a taxa nativa como paga;
- deixa o CobbleSafari continuar o fluxo normal de dungeon.

### Modo comando/NPC
Adiciona:

```mcfunction
/cobblebode dungeon enter <player>
```

Esse comando:
- consome 1 ticket;
- seta 30 minutos;
- escolhe aleatoriamente `dungeon_underground` ou `dungeon_distortion`;
- chama o comando nativo do CobbleSafari para abrir a dungeon.

## Como usar no NPC

```mcfunction
/cobblebode dungeon enter @initiator
```

## Como compilar no GitHub

1. Envie estes arquivos para um repositório.
2. Vá em **Actions**.
3. Rode o workflow **Build**.
4. Baixe o artifact.
5. Use o jar sem `-sources`.

## Como instalar no servidor

Coloque o jar em:

```text
mods/
```

Depois reinicie o servidor.

## Observação

O modo comando usa o comando nativo do CobbleSafari para abrir/spawnar a entrada da dungeon.  
Se o CobbleSafari exigir overworld para spawnar o portal, use a entrada física/portal no overworld ou o modo portal/interceptor.
