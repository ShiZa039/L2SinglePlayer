import type { hiddenRu } from "./hiddenRu";

// The same in English: the compiler asks for every key of the Russian ones.
export const hiddenEn: Record<keyof typeof hiddenRu, string> = {
	"home.ready": "The world takes a few minutes to load. The servers and the language models work without windows.",
	"home.wakeFailed": "The world did not wake: the game server closed or never started. The reason is in the log of the server: server\\game\\log\\java0.log. To see it on the screen, switch on “Show the windows of the servers and of the language models” in the settings and wake the world again.",
	"home.starting": "The server is loading, usually for a few minutes.",
	"home.stopping": "The server is saving the world and what the bots learned in this session. Wait until the world sleeps: do not switch the computer off, and do not close the windows of the servers if you have opened them.",
	"home.gameStopped": "The login server is running, the game server is not. If you have just woken the world, wait a little. If it stays like this for long, close the login server and wake the world again. Its window: the icon of the launcher by the clock\u00a0→\u00a0“Window of the login server”, then the cross.",
	"home.loginStopped": "The game server is running, the login server is not: you cannot enter the game. Stop the game server and wake the world again. Its window: the icon of the launcher by the clock\u00a0→\u00a0“Window of the game server”, and there Actions\u00a0→\u00a0Shutdown.",
	"home.unknown": "Could not find out whether the server is running. Do not wake the world until the launcher sees that the servers are not running: two servers at once spoil the world.",
	"home.databaseLost": "The world runs without its database: your progress is not saved. Close the game server and the login server, then wake the world again. Their windows are in the icon of the launcher by the clock.",

	"close.lives": "The launcher will close, the world will stay. The windows of the servers will appear minimized on the taskbar, the language models will go on working without windows.",
	"close.howToStop": "To stop the world, choose Actions\u00a0→\u00a0Shutdown in the window of the game server, confirm, and type the seconds, for example 10. When that window closes by itself, the world is saved, and the window of the login server can be closed with the cross. The language models work without windows: the launcher will close them the next time you put the world to sleep.",
	"close.sleep": "You can put the world to sleep first: it is saved, the servers and the language models close by themselves, and then the launcher closes too.",
	"close.databaseLost.lives": "The world runs without its database, and your progress is not saved. The launcher will close, the windows of the servers will appear on the taskbar - you can close them with the cross.",
	"close.starting.lives": "The launcher will close, the world will go on loading. The windows of the servers will appear on the taskbar, the language models work without windows.",
	"close.restarting.lives": "The launcher will close, the world will be saved and load again. The windows of the servers will appear on the taskbar, the language models work without windows.",
	"close.stopping.lives": "The launcher will close, the server will finish saving the world and what the bots learned, and close by itself. Until then do not close its window: it will appear on the taskbar.",
	"close.stopping.followed": "While the launcher is open, it will close the login server and the language models when the world sleeps. If you close it now, the world will finish saving by itself, and they will go on working: the window of the login server can be closed with the cross, the language models have no windows.",
	"close.stuck.slow": "The game server has still not closed: it may still be writing down the world and what the bots have learned. While it works, do not switch the computer off, do not end the servers and the language models, and do not close the windows of the servers if you have opened them.",
	"close.stuck.broken": "The saving of the world broke off, and the game server will not close by itself any more. The reason is in its window: the icon of the launcher by the clock\u00a0→\u00a0“Window of the game server”.",
	"close.stuck.windows": "If you close the launcher now, the servers and the language models will go on working: the windows of the servers will appear on the taskbar, the language models have no windows. For the help of the launcher choose “Stay”.",
	"close.login.lives": "The launcher will close, the login server will stay: its window will appear on the taskbar and can be closed with the cross.",

	"sleep.join": "Press “Put the world to sleep”, and the launcher will close the login server and the language models when the world sleeps.",
	"sleep.joined": "When the world sleeps, the launcher will close the login server and the language models.",
	"sleep.saving": "The world is being saved: the server writes down the world and what the bots have learned in this session. Do not switch the computer off, do not end the servers and the language models, and do not close the windows of the servers if you have opened them: that would cut the saving off.",
	"sleep.left": "Still working: {list}. End them in Task Manager (Ctrl+Shift+Esc, the tab “Details”) in the order they are named; the number in brackets is the “PID”. java.exe is the login server, llama-server.exe is a language model, cmd.exe is the start file of one of them. The login server can also be closed with the cross, if the line “Window of the login server” is available in the menu of the launcher icon by the clock.",
	"sleep.end.restartFailed": "The world stopped and did not start again. The reason is in the log of the server: server\\game\\log\\java0.log",
	"sleep.closed.notServed": "This version of the project cannot put the world to sleep from the launcher. You can stop it in the window of the game server: Actions\u00a0→\u00a0Shutdown. The window opens from the icon of the launcher by the clock.",
	"sleep.closed.noAnswer": "The server does not answer the launcher, so the world cannot be put to sleep from here. You can stop it in the window of the game server: Actions\u00a0→\u00a0Shutdown. The window opens from the icon of the launcher by the clock.",
	"sleep.closed.blind": "The world cannot be put to sleep from the launcher now. You can stop it in the window of the game server: Actions\u00a0→\u00a0Shutdown. The window opens from the icon of the launcher by the clock.",
	"sleep.closed.why": "The world cannot be put to sleep from the launcher. You can stop it in the window of the game server: Actions\u00a0→\u00a0Shutdown. The window opens from the icon of the launcher by the clock. The server says: {why}",
	"sleep.slowStart.text": "Several minutes have passed, and the new game server does not answer. It may still be loading. Look at its window: the icon of the launcher by the clock\u00a0→\u00a0“Window of the game server”. It shows what the server is doing.",
	"sleep.brokenOff.text": "The server says that the saving failed, and it will not close by itself any more. The reason is in its window: the icon of the launcher by the clock\u00a0→\u00a0“Window of the game server”. If you want to read it first, choose “Wait more”.",

	"setup.notAsleep.left": "The world is asleep, but some of its programs are still working. End them in Task Manager (Ctrl+Shift+Esc, the tab “Details”): java.exe is the login server, llama-server.exe is a language model, cmd.exe is the start file of one of them. The login server can also be closed with the cross, if the line “Window of the login server” is available in the menu of the launcher icon by the clock. Then press “Repeat”.",
	"setup.closed.world": "The world is running and cannot be put to sleep from here. Stop it first: Actions\u00a0→\u00a0Shutdown in the window of the game server. The window opens from the icon of the launcher by the clock.",
	"setup.closed.unknown": "Could not find out whether the world is asleep. The launcher will check again by itself.",
	"setup.ask.saved": "The world is running now. It will be saved and fall asleep, and the servers and the language models will close by themselves.",
};
