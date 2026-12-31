// SPDX-License-Identifier: GPL-3.0-only
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Windows.Forms;
using System.Drawing;
using System.Net.NetworkInformation;
using System.Security.Cryptography;
using Microsoft.Win32;

namespace LightLink {
    class Profile {
        public string Host="", Ssid="", Card="";
        public string[] Prefixes=new string[0];
        public bool Tls=true,Auto;
        public byte[] Secret=new byte[0];
        const DataProtectionScope Scope=DataProtectionScope.CurrentUser;
        static readonly string Folder=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"LightLink");
        static readonly string FileName=Path.Combine(Folder,"profile.dat");
        public void SetSecret(byte[] bytes) {
            try { Secret=ProtectedData.Protect(bytes,null,Scope); }
            finally { Array.Clear(bytes,0,bytes.Length); }
        }
        public byte[] Body() { return ProtectedData.Unprotect(Secret,null,Scope); }
        public bool Valid() {
            return Policy.Private(Host) && Prefixes.Length>0 && Prefixes.Length<=16 && Prefixes.All(Policy.Prefix)
                && (!String.IsNullOrWhiteSpace(Ssid) || Card.Length!=0) && (!Auto || Secret.Length!=0);
        }
        public bool SameTarget(Profile p) {
            return Host==p.Host && Tls==p.Tls && Card==p.Card && Ssid==p.Ssid && Prefixes.SequenceEqual(p.Prefixes);
        }
        public void Save() {
            Directory.CreateDirectory(Folder);
            using(var buffer=new MemoryStream()) using(var w=new BinaryWriter(buffer)) {
                w.Write(Host); w.Write(Ssid); w.Write(Card); w.Write(string.Join(",",Prefixes));
                w.Write(Tls); w.Write(Auto); w.Write(Secret.Length); w.Write(Secret); w.Flush();
                File.WriteAllBytes(FileName+".tmp",ProtectedData.Protect(buffer.ToArray(),null,Scope));
            }
            if(File.Exists(FileName)) File.Replace(FileName+".tmp",FileName,null);
            else File.Move(FileName+".tmp",FileName);
        }
        public static Profile Load() {
            if(!File.Exists(FileName)) return new Profile();
            using(var r=new BinaryReader(new MemoryStream(ProtectedData.Unprotect(File.ReadAllBytes(FileName),null,Scope)))) {
                var p=new Profile { Host=r.ReadString(),Ssid=r.ReadString(),Card=r.ReadString(),
                    Prefixes=r.ReadString().Split(','),Tls=r.ReadBoolean(),Auto=r.ReadBoolean() };
                p.Secret=r.ReadBytes(r.ReadInt32());
                if(!p.Valid()) throw new InvalidDataException();
                return p;
            }
        }
    }

    class Engine {
        class State {
            public List<long> Times=new List<long>();
            public DateTime Block,Outage,Recovered,Next;
            public int Failures;
            public string Message="等待检测";
        }
        readonly Dictionary<string,State> states=new Dictionary<string,State>();
        public volatile bool Running;
        public volatile bool Tripped;
        static long Now() { return DateTime.UtcNow.Ticks/TimeSpan.TicksPerSecond; }
        static DateTime Local() { return DateTime.UtcNow.AddHours(8); }
        string Inspect(Link link,Profile p,State s,bool readOnly) {
            if(s.Block>DateTime.UtcNow) return "限制时段，等待恢复";
            var page=link.Portal(p);
            var night=Local().AddHours(-12).Date;
            if(page==Page.Denied) {
                s.Block=DateTime.UtcNow.AddSeconds(90);
                if(Policy.Fast(Local())) s.Outage=night;
                return "限制时段，等待恢复";
            }
            if(page==Page.Bad) { if(!readOnly && p.Auto) Tripped=true; return "请核对凭据"; }
            if(link.Online()) {
                s.Failures=0;
                if(s.Outage==night) s.Recovered=night;
                return "互联网可用";
            }
            if(page==Page.Unknown) return "未识别门户";
            if(Policy.Fast(Local())) s.Outage=night;
            if(page!=Page.Login) return "已登录，外网未确认";
            if(readOnly || !p.Auto || !Running || Tripped) return "需要认证 · 未提交";
            if(s.Failures>=3) { Tripped=true; return "多次未确认联网"; }
            if(!Policy.Eligible(s.Times,Now())) return "等待冷却";
            byte[] data=p.Body();
            try {
                var result=link.Portal(p,data,delegate {
                    long now=Now();
                    if(!Policy.MaySend(Running,p.Auto,Tripped,s.Failures,s.Times,now)) return false;
                    s.Times.RemoveAll(x=>now-x>=300);
                    s.Times.Add(now); s.Failures++;
                    return true;
                });
                if(result==Page.Denied) { s.Block=DateTime.UtcNow.AddSeconds(90); s.Failures=0;return "限制时段"; }
                if(result==Page.Bad) { Tripped=true; return "凭据异常"; }
                return "已提交，等待复查";
            } finally { Array.Clear(data,0,data.Length); }
        }
        public string Scan(Profile p,bool readOnly,bool force) {
            var output=new List<string>();
            foreach(var link in Link.List(p)) {
                State s;
                if(!states.TryGetValue(link.Id,out s)) states[link.Id]=s=new State();
                if(force || readOnly || DateTime.UtcNow>=s.Next || Policy.Fast(Local()) && s.Recovered!=Local().AddHours(-12).Date) {
                    try { s.Message=Inspect(link,p,s,readOnly); }
                    catch { s.Message="连接未确认"; }
                    var t=Local();
                    int seconds=Policy.Fast(t) && s.Recovered!=t.AddHours(-12).Date ? 7 : 60;
                    if(!readOnly) s.Next=DateTime.UtcNow.AddSeconds(seconds);
                }
                output.Add(link.Label+" · "+s.Message);
            }
            return output.Count==0 ? "等待匹配的网卡和网络" : String.Join("    ",output);
        }
        public void Reset() {
            Tripped=false;
            foreach(var s in states.Values) { s.Failures=0; s.Next=DateTime.MinValue; }
        }
    }

    class App : Form {
        readonly Engine engine=new Engine();
        readonly TextBox host=new TextBox(), ssid=new TextBox(), ranges=new TextBox(), user=new TextBox(), pass=new TextBox();
        readonly ComboBox card=new ComboBox();
        readonly CheckBox tls=new CheckBox(), auto=new CheckBox(), boot=new CheckBox();
        readonly Label status=new Label();
        readonly Button run=new Button();
        readonly NotifyIcon tray=new NotifyIcon();
        readonly Timer timer=new Timer { Interval=1000 };
        readonly List<string> ids=new List<string>{""};
        readonly FlowLayoutPanel controls=new FlowLayoutPanel();
        Profile saved;
        volatile bool force;
        DateTime due;
        bool busy,quitting;
        const string RunKey=@"Software\Microsoft\Windows\CurrentVersion\Run";
        void Field(string label,Control input) {
            controls.Controls.Add(new Label { Text=label, Width=150, Height=31, TextAlign=ContentAlignment.MiddleLeft });
            input.Width=350;
            controls.Controls.Add(input);
            controls.SetFlowBreak(input,true);
        }
        Button ActionButton(string text,EventHandler action,Button button=null) {
            var b=button??new Button();
            b.Text=text; b.Size=new Size(162,40); b.Click+=action;
            controls.Controls.Add(b);
            return b;
        }
        Profile Read() {
            var p=new Profile { Host=host.Text.Trim(), Ssid=ssid.Text, Prefixes=ranges.Text.Replace('，',',').Split(',').Select(x=>x.Trim()).Distinct().ToArray(),
                Card=ids[card.SelectedIndex], Tls=tls.Checked };
            if(!p.Valid()) throw new ArgumentException();
            return p;
        }
        void Save(object sender,EventArgs e) {
            if(busy || engine.Running) { status.Text="请先停止监测并等待当前检测结束";return; }
            try {
                var p=Read();
                if(p.SameTarget(saved)) p.Secret=saved.Secret;
                else if(saved.Secret.Length!=0 && MessageBox.Show("变更网络将清除原有凭据，继续吗？","轻连",MessageBoxButtons.YesNo)!=DialogResult.Yes) return;
                if(user.Text.Length+pass.Text.Length>0) p.SetSecret(Policy.Form(user.Text,pass.Text));
                p.Auto=auto.Checked;
                if(!p.Valid()) { status.Text="请录入账号和密码后再启用认证";return; }
                if(p.Auto && MessageBox.Show("请确认旧工具已停用。HTTP 无法验证门户身份，存在凭据泄露风险。继续？","轻连",MessageBoxButtons.YesNo)!=DialogResult.Yes) return;
                p.Save(); saved=p; engine.Reset();
                using(var key=Registry.CurrentUser.CreateSubKey(RunKey)) {
                    if(boot.Checked) key.SetValue("LightLink","\""+Application.ExecutablePath+"\" --tray");
                    else key.DeleteValue("LightLink",false);
                }
                status.Text="配置已保存，点击开始监测生效";
            } catch { status.Text="保存失败，请核对内网 IPv4、网段、网卡及账号"; }
            finally { user.Clear(); pass.Clear(); }
        }
        async void Check(bool once) {
            if(busy || !once && !engine.Running) return;
            busy=true;
            try {
                var p=once?Read():saved;
                bool immediate=force;
                if(!once) { force=false;due=DateTime.UtcNow.AddSeconds(Policy.Fast(DateTime.UtcNow.AddHours(8))?7:15); }
                var message=await Task.Run(()=>engine.Scan(p,once,immediate));
                if(quitting || IsDisposed) return;
                if(engine.Tripped) {
                    Stop();
                    saved.Auto=false; auto.Checked=false; saved.Save();
                    status.Text="已停止自动认证 · "+message;
                    tray.ShowBalloonTip(6000,"轻连","自动认证已停用，请检查配置",ToolTipIcon.Warning);
                } else if(once || engine.Running) status.Text=(once?"仅检测":saved.Auto?"自动":"只读")+"  |  "+message;
            } catch { status.Text="请检查网络配置、权限及连接"; }
            finally { busy=false; }
        }
        void Stop() {
            engine.Running=false; timer.Stop(); run.Text="开始监测"; status.Text="监测已停止";
        }
        void Toggle() {
            if(engine.Running) { Stop();return; }
            if(busy || engine.Tripped) { status.Text="请等待检测结束或重新保存配置";return; }
            try {
                if(!Read().SameTarget(saved) || auto.Checked!=saved.Auto || user.Text.Length+pass.Text.Length>0) throw new ArgumentException();
                engine.Running=true; status.Text=saved.Auto?"自动认证监测中":"只读监测中"; force=true; run.Text="停止监测"; timer.Start();Check(false);
            } catch { status.Text="请先保存配置"; }
        }
        void Restore() { Show(); WindowState=FormWindowState.Normal; Activate(); }
        void AddressChanged(object sender,EventArgs e) { force=true; }
        internal App(bool background) {
            Text="轻连 · LightLink"; Font=new Font("Microsoft YaHei UI",10);
            ClientSize=new Size(595,620); StartPosition=FormStartPosition.CenterScreen;
            controls.Dock=DockStyle.Fill; controls.Padding=new Padding(22); controls.AutoScroll=true;
            Controls.Add(controls);
            var heading=new Label { Text="轻连   /   网络设置",Font=new Font(Font.FontFamily,16,FontStyle.Bold),Width=485,Height=46 };
            controls.Controls.Add(heading); controls.SetFlowBreak(heading,true);
            try { saved=Profile.Load(); } catch { saved=new Profile(); }
            card.DropDownStyle=ComboBoxStyle.DropDownList;card.Items.Add("不使用有线");
            foreach(var n in NetworkInterface.GetAllNetworkInterfaces().Where(n=>n.NetworkInterfaceType==NetworkInterfaceType.Ethernet)) {
                ids.Add(n.Id);card.Items.Add(n.Name);
            }
            card.SelectedIndex=Math.Max(0,ids.IndexOf(saved.Card));
            ssid.Text=saved.Ssid; host.Text=saved.Host; ranges.Text=string.Join(",",saved.Prefixes);
            tls.Checked=saved.Tls; auto.Checked=saved.Auto;
            using(var k=Registry.CurrentUser.OpenSubKey(RunKey)) boot.Checked=k!=null && k.GetValue("LightLink")!=null;
            Field("门户内网 IPv4",host); Field("网段（如 10.41）",ranges);
            Field("Wi-Fi 名称",ssid); Field("指定有线网卡",card);
            tls.Text="使用 HTTPS（证书必须匹配 IP）"; Field("协议",tls);
            user.UseSystemPasswordChar=pass.UseSystemPasswordChar=true;
            Field("账号（留空沿用）",user);Field("密码（留空沿用）",pass);
            auto.Text="自动认证，默认仅检测";Field("运行模式",auto);
            boot.Text="登录 Windows 后启动并监测";Field("启动方式",boot);
            ActionButton("保存配置",Save);
            ActionButton("仅检测一次",delegate { Check(true); });
            ActionButton("开始监测",delegate { Toggle(); },run);
            ActionButton("清除凭据",delegate {
                if(busy || engine.Running || !saved.Valid()) { status.Text="请先停止并等待检测结束";return; }
                if(MessageBox.Show("清除本程序保存的认证信息？","轻连",MessageBoxButtons.YesNo)!=DialogResult.Yes) return;
                saved.Secret=new byte[0];saved.Auto=auto.Checked=false; user.Clear();pass.Clear();
                try { saved.Save();status.Text="已清除"; } catch { status.Text="清除失败"; }
            });
            ActionButton("隐藏到托盘",delegate { Hide(); });
            ActionButton("退出",delegate { quitting=true;Close(); });
            status.Width=502;status.Height=54;status.Text="默认不提交认证 · 多个网段用逗号分隔";
            controls.Controls.Add(status);
            tray.Icon=SystemIcons.Application;tray.Text="轻连";tray.Visible=true;
            tray.DoubleClick+=delegate { Restore(); };
            tray.ContextMenuStrip=new ContextMenuStrip();
            tray.ContextMenuStrip.Items.Add("显示轻连",null,delegate { Restore(); });
            tray.ContextMenuStrip.Items.Add("停止监测",null,delegate { Stop(); });
            tray.ContextMenuStrip.Items.Add("退出",null,delegate { quitting=true;Close(); });
            timer.Tick+=delegate {
                if(!busy && (force || DateTime.UtcNow>=due)) Check(false);
            };
            NetworkChange.NetworkAddressChanged+=AddressChanged;
            FormClosing+=(sender,e)=> {
                if(!quitting && e.CloseReason==CloseReason.UserClosing) { e.Cancel=true;Hide();return; }
                Stop();NetworkChange.NetworkAddressChanged-=AddressChanged;tray.Dispose();
            };
            Shown+=delegate { if(background && saved.Valid()) { Toggle();if(engine.Running) Hide(); } };
        }
        [STAThread] static void Main(string[] args) {
            bool first;
            using(var guard=new System.Threading.Mutex(true,@"Local\LightLink.Portal",out first)) {
                if(!first) return;
                Application.EnableVisualStyles();
                Application.Run(new App(args.Contains("--tray")));
            }
        }
    }
}
