# aivrelon-10: any AI in Plugin Studio

Status: plan
Branch: `aivrelon-10`. Done right after `aivrelon-6`.

## Why

In Plugin Studio it must be possible to ask anyone: Kimi, Claude, Codex or another AI. Now the list shows only those of the three programs that were found on the computer. If one was found, it seems the others are not supported. Your own AI cannot be added.

## Requirements

- **AR-01.** Codex, Kimi and Claude are always visible in the list. If a program is absent, beside it is written that it has to be installed, and how.
- **AR-02.** If the sign-in to a program has expired, Studio says so in simple words and names the sign-in command.
- **AR-03.** Your own AI can be added: name, server address and model. Any server with the usual OpenAI protocol will do: on this computer (Ollama, LM Studio, llama.cpp) or on the internet.
- **AR-04.** A server on the internet needs a key. The person types it, the key is kept in the system's protected store, not in a settings file. It goes only to this address and only over https.
- **AR-05.** The list of models is loaded from the server; a model can also be typed by hand. There is a test button.
- **AR-06.** The chosen AI answers everywhere: creating a plugin, a question, an edit, Fix with AI, porting a JetBrains plugin.
- **AR-07.** The AI can be changed in the middle of work, the conversation and files remain.
- **AR-08.** Before sending it is visible to whom the text goes. For a server on the internet its address is named.
- **AR-09.** AI still receives no tools: Studio writes the files and only after consent.

## Check

Tests with a fake server: answer, list of models, wrong key, broken connection, cancel. A walk in the window. Real answers: Kimi and Codex; Claude after the owner signs in to the `claude` program again.
