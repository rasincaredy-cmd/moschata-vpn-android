package main

// Кэш кредов VK Teams на диске: приложение перезапускает клиент при каждом
// переподключении, и без него каждый раз регистрировались бы новые гости.
// Файл лежит в приватной папке приложения, права 0600.
//
// Креды берутся из файла почти до конца срока (~8 ч). Чтобы нерабочий TURN не
// залипал на всё это время, туннель помечает запись «на проверке», когда
// начинает её использовать, и снимает пометку, как только поток на ней
// поднялся. Запись, которая осталась на проверке с прошлого запуска, ни разу
// не дала рабочего потока — её выбрасываем и регистрируем нового гостя.

import (
	"encoding/json"
	"log"
	"os"
	"path/filepath"
	"strconv"
	"sync"
	"time"
)

type teamsStored struct {
	Creds   TurnCredentials
	Pending bool `json:",omitempty"`
}

var (
	teamsStoreMu   sync.Mutex
	teamsCacheFile string // пусто — на диск не пишем
	// teamsTrackUse включает пометки «на проверке»: только в процессе туннеля.
	// Пинг и диагностика потоков не поднимают и подтвердить креды не могут.
	teamsTrackUse bool
	// teamsOwnPending — записи, которые на проверку поставил этот процесс.
	teamsOwnPending = map[string]bool{}
)

// enableTeamsUseTracking вызывается перед запуском воркеров туннеля.
func enableTeamsUseTracking() {
	teamsStoreMu.Lock()
	defer teamsStoreMu.Unlock()
	teamsTrackUse = true
}

func setTeamsCacheFile(path string) {
	teamsStoreMu.Lock()
	defer teamsStoreMu.Unlock()
	teamsCacheFile = path
}

// readTeamsStoreLocked: при повреждении или ошибке чтения основного файла
// пробует восстановить данные из резервной копии .bak.
func readTeamsStoreLocked() map[string]teamsStored {
	entries := map[string]teamsStored{}
	if teamsCacheFile == "" {
		return entries
	}
	tryRead := func(path string) (map[string]teamsStored, bool) {
		raw, err := os.ReadFile(path)
		if err != nil || len(raw) == 0 {
			return nil, false
		}
		var parsed map[string]teamsStored
		if err := json.Unmarshal(raw, &parsed); err != nil || parsed == nil {
			return nil, false
		}
		return parsed, true
	}
	if parsed, ok := tryRead(teamsCacheFile); ok {
		if len(parsed) > 0 {
			return parsed
		}
		if bak, bakOK := tryRead(teamsCacheFile + ".bak"); bakOK && len(bak) > 0 {
			return bak
		}
		return parsed
	}
	if bak, bakOK := tryRead(teamsCacheFile + ".bak"); bakOK {
		log.Printf("[VK Teams] Основной кэш повреждён, восстановлено из резервной копии")
		return bak
	}
	return entries
}

func writeFileAtomic(path string, data []byte) error {
	tmp, err := os.CreateTemp(filepath.Dir(path), "teams-*.tmp")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	_, err = tmp.Write(data)
	if closeErr := tmp.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		return err
	}
	return os.Rename(tmp.Name(), path)
}

func writeTeamsStoreLocked(entries map[string]teamsStored) {
	if teamsCacheFile == "" {
		return
	}
	raw, err := json.Marshal(entries)
	if err != nil {
		log.Printf("[VK Teams] Кэш кредов не сохранён: %v", err)
		return
	}
	if err := writeFileAtomic(teamsCacheFile, raw); err != nil {
		log.Printf("[VK Teams] Кэш кредов не сохранён: %v", err)
		return
	}
	if len(entries) > 0 {
		_ = writeFileAtomic(teamsCacheFile+".bak", raw)
	}
}

func loadTeamsStored(cacheID int, now time.Time) (TurnCredentials, bool) {
	teamsStoreMu.Lock()
	defer teamsStoreMu.Unlock()
	entries := readTeamsStoreLocked()
	key := strconv.Itoa(cacheID)
	e, ok := entries[key]
	if !ok || !now.Add(teamsReuseMinLeft).Before(e.Creds.ExpiresAt) ||
		e.Creds.Username == "" || e.Creds.Password == "" || len(e.Creds.ServerAddrs) == 0 {
		return TurnCredentials{}, false
	}
	if e.Pending && !teamsOwnPending[key] {
		log.Printf("[VK Teams] На сохранённых кредах в прошлый раз не поднялся ни один поток — беру новые")
		delete(entries, key)
		writeTeamsStoreLocked(entries)
		return TurnCredentials{}, false
	}
	if teamsTrackUse && !e.Pending {
		e.Pending = true
		entries[key] = e
		writeTeamsStoreLocked(entries)
		teamsOwnPending[key] = true
	}
	return e.Creds, true
}

func saveTeamsStored(cacheID int, creds TurnCredentials) {
	if creds.Username == "" || creds.Password == "" || len(creds.ServerAddrs) == 0 {
		return
	}
	teamsStoreMu.Lock()
	defer teamsStoreMu.Unlock()
	entries := readTeamsStoreLocked()
	key := strconv.Itoa(cacheID)
	entries[key] = teamsStored{Creds: creds, Pending: teamsTrackUse}
	writeTeamsStoreLocked(entries)
	if teamsTrackUse {
		teamsOwnPending[key] = true
	}
}

// confirmTeamsStored снимает пометку «на проверке»: на этих кредах поднялся поток.
func confirmTeamsStored(cacheID int) {
	teamsStoreMu.Lock()
	defer teamsStoreMu.Unlock()
	key := strconv.Itoa(cacheID)
	if !teamsOwnPending[key] {
		return
	}
	delete(teamsOwnPending, key)
	entries := readTeamsStoreLocked()
	if e, ok := entries[key]; ok && e.Pending {
		e.Pending = false
		entries[key] = e
		writeTeamsStoreLocked(entries)
	}
}

func dropTeamsStored(cacheID int) {
	teamsStoreMu.Lock()
	defer teamsStoreMu.Unlock()
	entries := readTeamsStoreLocked()
	key := strconv.Itoa(cacheID)
	delete(teamsOwnPending, key)
	if _, ok := entries[key]; ok {
		delete(entries, key)
		writeTeamsStoreLocked(entries)
	}
}
