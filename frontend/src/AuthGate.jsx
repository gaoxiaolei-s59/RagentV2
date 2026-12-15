import { useEffect, useState } from 'react'
import { ArrowRight, Eye, EyeOff, LoaderCircle, LockKeyhole, UserRound } from 'lucide-react'
import * as api from './api'

function LoginForm({ onLogin, message }) {
  const [show, setShow] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  async function submit(event) {
    event.preventDefault()
    if (busy) return
    const fields = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      await api.login(fields.get('userName').trim(), fields.get('password'))
      onLogin(await api.currentUser())
    } catch (err) {
      setError(err.message)
    } finally {
      setBusy(false)
    }
  }

  return <form className="login-card" onSubmit={submit}>
    <img src="/crane.svg" alt="" />
    <h1>登录 RAgent</h1>
    <label htmlFor="username">用户名</label>
    <div className="field">
      <UserRound />
      <input id="username" name="userName" autoComplete="username" placeholder="请输入用户名"
        maxLength={64} required disabled={busy} />
    </div>
    <label htmlFor="password">密码</label>
    <div className="field">
      <LockKeyhole />
      <input id="password" type={show ? 'text' : 'password'} name="password"
        autoComplete="current-password" placeholder="请输入密码" required disabled={busy} />
      <button className="icon" type="button" aria-label={show ? '隐藏密码' : '显示密码'}
        onClick={() => setShow(!show)}>{show ? <EyeOff /> : <Eye />}</button>
    </div>
    {(error || message) && <p role="alert">{error || message}</p>}
    <button className="primary" disabled={busy}>
      {busy ? <>登录中<LoaderCircle className="spin" /></> : <>登录<ArrowRight /></>}
    </button>
  </form>
}

/** 先确认服务端身份，再挂载聊天页面。退出或过期时卸载整棵会话组件树。 */
export default function AuthGate({ children }) {
  const [user, setUser] = useState(null)
  const [checking, setChecking] = useState(api.hasSession)
  const [message, setMessage] = useState('')

  useEffect(() => {
    const unsubscribe = api.onSessionExpired(() => {
      setUser(null)
      setMessage('登录已过期，请重新登录')
    })
    if (api.hasSession()) {
      api.currentUser().then(setUser).catch(err => setMessage(err.message))
        .finally(() => setChecking(false))
    }
    return unsubscribe
  }, [])

  async function logout() {
    setChecking(true)
    setMessage('')
    setUser(null)
    try {
      await api.logout()
    } catch (err) {
      setMessage('已清除本页登录状态。' + err.message)
    } finally {
      setChecking(false)
    }
  }

  if (user) return children(user, logout)
  return <div className={'app' + (localStorage.getItem('theme') === 'dark' ? ' dark' : '')}>
    <main className="login">
      {checking ? <div role="status"><LoaderCircle className="spin" />正在同步登录状态…</div>
        : <LoginForm onLogin={setUser} message={message} />}
    </main>
  </div>
}
