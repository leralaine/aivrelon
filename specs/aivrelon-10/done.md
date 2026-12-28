# aivrelon-10: what was done

**List of AIs.** Codex, Kimi and Claude are always visible. A program that is absent is marked `not installed`; if chosen, Studio says how to install it. The AI can be changed at any moment, the conversation and files remain.

**Your own AI.** The **+** button beside the list. A name, address and model are needed; known servers (Ollama, LM Studio, llama.cpp, OpenAI, Anthropic, Google Gemini, DeepSeek, Mistral, OpenRouter) are chosen from a list. **Load models** loads the models, **Test** asks a short question.

**Key.** Stored in the Mac keychain, in the protected store of Windows or Linux, and not in the settings. If there is no store, the key lives until Studio is closed, and that is said. The key goes only to the given address; to the internet only over https, redirects are off.

**Who answers.** The chosen AI works everywhere: creating a plugin, an edit, a question, Fix with AI, porting a JetBrains plugin. Under the request field it says to whom the text goes, for a server on the internet its address.

**Errors** are explained in words: a key is needed, the key did not fit, no such model, requests ran out, no connection.

## How it was checked

- `AiTest`: a fake server, a wrong key, a redirect, a stop, addresses, settings. The real Mac keychain was checked by writing and removing a trial key.
- A walk in the window: add your own AI, load models, test, create a plugin with it, switch to Claude.
- Real Kimi and ChatGPT answered in Studio during the check of aivrelon-4; how they are started did not change.
- Real answers of Claude (the sign-in to the `claude` program had expired) and of servers on the internet were not checked: the latter need someone's key.
