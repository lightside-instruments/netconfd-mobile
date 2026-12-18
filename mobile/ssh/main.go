// Package main exports the SSH transport to the yuma123 worker thread.
package main

import "C"
import (
	"bytes"
	"crypto/ed25519"
	"crypto/rand"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
	"unsafe"

	"golang.org/x/crypto/ssh"
)

type server struct {
	net.Listener
	config        ssh.ServerConfig
	socket, magic string
	wg            sync.WaitGroup
	mu            sync.Mutex
	clients       map[net.Conn]bool
	stopping      bool
}

// Only the single yuma123 worker calls the exported functions.
var current *server

func hostKey(dir string) (ssh.Signer, error) {
	path := filepath.Join(dir, "host.ed25519")
	seed, err := os.ReadFile(path)
	if os.IsNotExist(err) {
		seed = make([]byte, ed25519.SeedSize)
		if _, err = rand.Read(seed); err != nil {
			return nil, err
		}
		tmp, err := os.CreateTemp(dir, ".host-")
		if err != nil {
			return nil, err
		}
		defer os.Remove(tmp.Name())
		_, err = tmp.Write(seed)
		closeErr := tmp.Close()
		if err != nil {
			return nil, err
		}
		if closeErr != nil {
			return nil, closeErr
		}
		if err = os.Rename(tmp.Name(), path); err != nil {
			return nil, err
		}
	} else if err != nil {
		return nil, err
	}
	if len(seed) != ed25519.SeedSize {
		return nil, errors.New("invalid host key")
	}
	return ssh.NewSignerFromKey(ed25519.NewKeyFromSeed(seed))
}

//export ymSSHBind
func ymSSHBind(directory, authorized, magic *C.char, port C.int, fingerprint *C.char) C.int {
	line := strings.TrimSpace(C.GoString(authorized))
	if strings.ContainsAny(line, "\r\n") {
		return -4
	}
	key, _, options, rest, err := ssh.ParseAuthorizedKey([]byte(line))
	if err != nil || len(options) != 0 || len(rest) != 0 || key.Type() != ssh.KeyAlgoED25519 {
		return -4
	}
	dir := C.GoString(directory)
	signer, err := hostKey(dir)
	if err != nil {
		return -5
	}
	s := &server{socket: filepath.Join(dir, "s"), magic: C.GoString(magic), clients: make(map[net.Conn]bool)}
	s.config.MaxAuthTries = 3
	s.config.PublicKeyCallback = func(m ssh.ConnMetadata, k ssh.PublicKey) (*ssh.Permissions, error) {
		if m.User() == "instrument" && bytes.Equal(k.Marshal(), key.Marshal()) {
			return nil, nil
		}
		return nil, errors.New("unauthorized")
	}
	s.config.AddHostKey(signer)
	s.Listener, err = net.Listen("tcp4", ":"+strconv.Itoa(int(port)))
	if err != nil && port == 830 {
		s.Listener, err = net.Listen("tcp4", ":10830")
	}
	if err != nil {
		return -6
	}
	copy(unsafe.Slice((*byte)(unsafe.Pointer(fingerprint)), 64), ssh.FingerprintSHA256(signer.PublicKey())+"\x00")
	current = s
	return C.int(s.Addr().(*net.TCPAddr).Port)
}

//export ymSSHServe
func ymSSHServe() {
	s := current
	s.wg.Add(1)
	go func() {
		defer s.wg.Done()
		for {
			c, err := s.Accept()
			if err != nil {
				return
			}
			s.mu.Lock()
			if s.stopping || len(s.clients) >= 4 {
				s.mu.Unlock()
				c.Close()
				continue
			}
			s.clients[c] = true
			s.wg.Add(1)
			s.mu.Unlock()
			go s.session(c)
		}
	}()
}

//export ymSSHStop
func ymSSHStop() {
	s := current
	if s == nil {
		return
	}
	s.mu.Lock()
	s.stopping = true
	s.Close()
	for c := range s.clients {
		c.Close()
	}
	s.mu.Unlock()
	s.wg.Wait()
	current = nil
}

func (s *server) session(c net.Conn) {
	defer s.wg.Done()
	defer func() { c.Close(); s.mu.Lock(); delete(s.clients, c); s.mu.Unlock() }()
	c.SetDeadline(time.Now().Add(15 * time.Second))
	conn, channels, requests, err := ssh.NewServerConn(c, &s.config)
	if err != nil {
		return
	}
	defer conn.Close()
	go ssh.DiscardRequests(requests)
	next, ok := <-channels
	if !ok {
		return
	}
	if next.ChannelType() != "session" {
		next.Reject(ssh.UnknownChannelType, "NETCONF only")
		return
	}
	ch, reqs, err := next.Accept()
	if err != nil {
		return
	}
	defer ch.Close()
	go func() {
		for extra := range channels {
			extra.Reject(ssh.Prohibited, "one channel per connection")
		}
	}()
	for req := range reqs {
		if req.Type == "env" {
			req.Reply(false, nil)
			continue
		}
		var sub struct{ Name string }
		if req.Type != "subsystem" || ssh.Unmarshal(req.Payload, &sub) != nil || sub.Name != "netconf" {
			req.Reply(false, nil)
			return
		}
		agent, err := net.DialTimeout("unix", s.socket, 2*time.Second)
		if err != nil {
			req.Reply(false, nil)
			return
		}
		defer agent.Close()
		_, err = fmt.Fprintf(agent, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ncx-connect xmlns=\"http://netconfcentral.org/ns/yuma-ncx\" version=\"1\" user=\"instrument\" address=\"%s\" magic=\"%s\" transport=\"ssh\" port=\"%d\" />\n]]>]]>", c.RemoteAddr().(*net.TCPAddr).IP, s.magic, s.Addr().(*net.TCPAddr).Port)
		if err != nil || req.Reply(true, nil) != nil {
			return
		}
		c.SetDeadline(time.Time{})
		go ssh.DiscardRequests(reqs)
		go func() { io.Copy(agent, ch); agent.Close() }()
		io.Copy(ch, agent)
		ch.SendRequest("exit-status", false, ssh.Marshal(struct{ Status uint32 }{0}))
		return
	}
}
func main() {}
