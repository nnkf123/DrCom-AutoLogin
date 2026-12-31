// SPDX-License-Identifier: GPL-3.0-only
using System;
using System.Collections.Generic;
using System.Linq;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;

namespace LightLink {
    enum Page { Unknown, Login, Online, Denied, Bad }
    static class Policy {
        internal static bool Private(string value) {
            IPAddress a;
            if(!IPAddress.TryParse(value,out a) || a.AddressFamily!=AddressFamily.InterNetwork || a.ToString()!=value) return false;
            byte[] b=a.GetAddressBytes();
            return b[0]==10 || b[0]==172 && b[1]>=16 && b[1]<=31 || b[0]==192 && b[1]==168;
        }
        internal static bool Prefix(string text) {
            byte b;
            return text.StartsWith("10.") && byte.TryParse(text.Substring(3),out b) && "10."+b==text;
        }
        internal static bool Match(string ip,string[] allowed,bool wired,bool enabled,string ssid,string expected) {
            return Private(ip) && allowed.Any(x=>Prefix(x) && ip.StartsWith(x+".",StringComparison.Ordinal))
                && (wired ? enabled : !String.IsNullOrWhiteSpace(expected) && ssid==expected);
        }
        internal static Page Classify(string html) {
            string text=Regex.Replace(html,@"(?is)<(script|style)\b.*?</\1>|<[^>]+>","",RegexOptions.None,TimeSpan.FromMilliseconds(250));
            foreach(Match msg in Regex.Matches(html,@"(?i)msga\s*=\s*'([^']*)'")) text+=" "+msg.Groups[1].Value;
            if(Regex.IsMatch(text,@"(时段|时间段|时间范围).{0,16}(禁止|不允许|不能|限制)|不在.{0,8}(上网|使用|允许).{0,6}(时间|时段)|禁止.{0,8}时段")) return Page.Denied;
            if(Regex.IsMatch(text,"密码错误|密码不正确|账号不存在|用户名错误|账户不存在|账号或密码|密码有误")) return Page.Bad;
            if(html.Contains("注销")) return Page.Online;
            return html.Contains("DDDDD") && Regex.IsMatch(html,@"(?i)upass|Dr\.COM") ? Page.Login : Page.Unknown;
        }
        internal static byte[] Form(string name,string password) {
            if(String.IsNullOrWhiteSpace(name) || String.IsNullOrEmpty(password)) throw new ArgumentException();
            using(var md=MD5.Create()) {
                var input=Encoding.UTF8.GetBytes("2"+password+"12345678");
                var hash=BitConverter.ToString(md.ComputeHash(input)).Replace("-","").ToLowerInvariant();
                Array.Clear(input,0,input.Length);
                return Encoding.ASCII.GetBytes("DDDDD="+WebUtility.UrlEncode(name.Trim())+"&upass="+hash+
                    "123456782&R1=0&R2=1&para=00&0MKKey=123456&v6ip=");
            }
        }
        internal static bool Fast(DateTime t) {
            int m=t.Hour*60+t.Minute;
            return m>=1420 && m<=1430 || m>=1437 || m<=5 || m>=7 && m<=13;
        }
        internal static bool MaySend(bool running,bool auto,bool tripped,int failures,IEnumerable<long> times,long now) {
            return running && auto && !tripped && failures<3 && Eligible(times,now);
        }
        internal static bool Eligible(IEnumerable<long> times,long now) {
            return times.All(x=>now-x>=30) && times.Count(x=>now-x<300)<3;
        }
    }
    static class Wifi {
        [DllImport("wlanapi.dll")] static extern uint WlanOpenHandle(uint version,IntPtr reserved,out uint actual,out IntPtr handle);
        [DllImport("wlanapi.dll")] static extern uint WlanQueryInterface(IntPtr h,ref Guid id,uint code,IntPtr reserved,out uint size,out IntPtr data,out uint kind);
        [DllImport("wlanapi.dll")] static extern void WlanFreeMemory(IntPtr data);
        [DllImport("wlanapi.dll")] static extern uint WlanCloseHandle(IntPtr h,IntPtr reserved);
        internal static string Name(string id) {
            IntPtr h=IntPtr.Zero, data=IntPtr.Zero;
            try {
                uint v,size,kind;
                Guid guid=Guid.Parse(id);
                if(WlanOpenHandle(2,IntPtr.Zero,out v,out h)!=0) return null;
                // current_connection: DOT11_SSID follows two enums and WCHAR[256].
                if(WlanQueryInterface(h,ref guid,7,IntPtr.Zero,out size,out data,out kind)!=0 || size<556 || Marshal.ReadInt32(data)!=1) return null;
                int n=Marshal.ReadInt32(data,520);
                if(n<1 || n>32) return null;
                var bytes=new byte[n];
                Marshal.Copy(IntPtr.Add(data,524),bytes,0,n);
                return new UTF8Encoding(false,true).GetString(bytes);
            } catch { return null; }
            finally {
                if(data!=IntPtr.Zero) WlanFreeMemory(data);
                if(h!=IntPtr.Zero) WlanCloseHandle(h,IntPtr.Zero);
            }
        }
    }
    class Link {
        internal string Id,Ip;
        internal bool Wired;
        internal string Label { get { return Wired?"有线":"无线"; } }
        internal static IEnumerable<Link> List(Profile p) {
            foreach(var nic in NetworkInterface.GetAllNetworkInterfaces()) {
                if(nic.OperationalStatus!=OperationalStatus.Up) continue;
                bool wired=nic.NetworkInterfaceType==NetworkInterfaceType.Ethernet;
                if(wired ? nic.Id!=p.Card : nic.NetworkInterfaceType!=NetworkInterfaceType.Wireless80211) continue;
                var name=wired ? null : Wifi.Name(nic.Id);
                foreach(var a in nic.GetIPProperties().UnicastAddresses) {
                    if(a.Address.AddressFamily!=AddressFamily.InterNetwork || a.DuplicateAddressDetectionState!=DuplicateAddressDetectionState.Preferred) continue;
                    string ip=a.Address.ToString();
                    if(!Policy.Match(ip,p.Prefixes,wired,nic.Id==p.Card,name,p.Ssid)) continue;
                    yield return new Link { Id=nic.Id,Ip=ip,Wired=wired };
                    break;
                }
            }
        }
        internal bool Same(Profile p) { return List(p).Any(a=>a.Id==Id && a.Ip==Ip && a.Wired==Wired); }
        internal bool Online() {
            foreach(var target in new[]{"223.5.5.5 dns.alidns.com","1.12.12.12 doh.pub"}) {
                var pair=target.Split(' ');
                try {
                    using(var tcp=new TcpClient(new IPEndPoint(IPAddress.Parse(Ip),0))) {
                        tcp.ReceiveTimeout=tcp.SendTimeout=3000;
                        var ar=tcp.BeginConnect(IPAddress.Parse(pair[0]),443,null,null);
                        if(!ar.AsyncWaitHandle.WaitOne(3000)) continue;
                        tcp.EndConnect(ar);
                        using(var tls=new SslStream(tcp.GetStream(),false)) {
                            var start=tls.BeginAuthenticateAsClient(pair[1],null,SslProtocols.Tls12,false,null,null);
                            if(!start.AsyncWaitHandle.WaitOne(3500)) continue;
                            tls.EndAuthenticateAsClient(start);
                            return true;
                        }
                    }
                } catch { }
            }
            return false;
        }
        internal Page Portal(Profile p,byte[] data=null,Func<bool> guard=null) {
            if(!Policy.Private(p.Host)) throw new InvalidOperationException();
            var req=(HttpWebRequest)WebRequest.Create((p.Tls?"https://":"http://")+p.Host+(data==null?"/":"/0.htm"));
            req.Proxy=null; req.AllowAutoRedirect=false; req.KeepAlive=false;
            req.UserAgent="Mozilla/5.0"; req.Timeout=req.ReadWriteTimeout=5000;
            req.ConnectionGroupName=Id+"-"+Ip;
            req.ServicePoint.BindIPEndPointDelegate=(point,remote,retries)=> {
                if(retries>0) throw new IOException();
                return new IPEndPoint(IPAddress.Parse(Ip),0);
            };
            try {
                if(data!=null) {
                    req.Method="POST"; req.ContentType="application/x-www-form-urlencoded";
                    req.ContentLength=data.Length;
                    req.AllowWriteStreamBuffering=false;
                    using(var stream=req.GetRequestStream()) {
                        if(!Same(p) || guard==null || !guard()) throw new InvalidOperationException();
                        stream.Write(data,0,data.Length);
                    }
                }
                using(var response=(HttpWebResponse)req.GetResponse()) {
                    if(response.StatusCode!=HttpStatusCode.OK) throw new IOException();
                    using(var stream=response.GetResponseStream()) {
                        var buf=new byte[131073]; int length=0,read;
                        var timer=System.Diagnostics.Stopwatch.StartNew();
                        while((read=stream.Read(buf,length,buf.Length-length))>0) {
                            length+=read;
                            if(length==buf.Length || timer.ElapsedMilliseconds>6000) throw new IOException();
                        }
                        return Policy.Classify(Encoding.GetEncoding("GB18030").GetString(buf,0,length));
                    }
                }
            } finally { req.Abort(); }
        }
    }
}
