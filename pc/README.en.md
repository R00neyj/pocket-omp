# pi-sync

[한국어](README.md) | **English**

An omp extension that shares the notes, to-dos and your own skills of Pocket Pi on your phone with omp on your computer, through a private GitHub repository. It also lets you chat with Pocket Pi in a terminal.

## Before you start

- `git`, with an HTTPS login that can push to the repository (Git Credential Manager, or `gh auth login` and then `gh auth setup-git`)
- A **private** repository on GitHub. It may be empty.

## Install

```
omp plugin marketplace add R00neyj/pocket-omp
omp plugin install pi-sync@pocket-omp
```

- Get a new version with `omp plugin marketplace update pocket-omp`, then `omp plugin upgrade pi-sync@pocket-omp`.
- With a profile, install into it: `omp --profile <name> plugin ...`.
- If you installed it earlier by copying files, delete the folder `~/.omp/agent/extensions/pi-sync`, or the extension loads twice. Your notes and connection are in `~/.omp/agent/pi-sync` and stay.

## Connect

Start omp again and type:

```
/pi-sync <owner>/<repo>
```

- `/pi-sync` syncs now and shows the state. Skills that wait for your review are read, applied or refused here too.
- Notes and open to-dos go into the conversation as information. The model changes them with `pi_remember`, `pi_forget`, `pi_todo_add`, `pi_todo_done` and `pi_todo_list`.
- Items that look like secrets are not sent, and you are told. They are found by shape only, so do not write passwords down.
- Nothing is sent when the repository is public, or when it cannot be checked.
- Skills on this computer are not uploaded, and your additions to the skills built into the phone app (`skill-changes`) are not used here.

## Chat with Pocket Pi on your computer

Type this once in omp:

```
/pi-sync home
```

It makes the folder `pocket-pi` in your home folder with Pocket Pi's instructions (`AGENTS.md`), and the command `pocket-pi` in `~/.local/bin`. If that folder is not on your PATH, it asks whether to add it. From then on, type `pocket-pi` in any terminal to go on with the last chat.

- Edit `pocket-pi/AGENTS.md` to change how it talks or works. Running the command again keeps your changes. To get the original back, delete the file and run the command again.
- It notes what will matter next time without being asked, and those notes reach your phone too.
- Run in a named profile, `pocket-pi` opens with that profile. There is one command, so the last profile wins.
- The chat itself is not shared with the phone, and the phone's notifications, calendar and screen cannot be seen from here.

## Disconnect and delete

- `/pi-sync off` only disconnects. Notes and skills stay on this computer and are still used.
- `/pi-sync off delete` deletes the copy too. The repository is left as it is.
- To remove the extension, run `omp plugin uninstall pi-sync@pocket-omp`. Delete the folder `pocket-pi` and the command `pocket-pi` in `~/.local/bin` yourself.
